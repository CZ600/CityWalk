package com.citywalk.coupon.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.citywalk.coupon.config.CouponProperties;
import com.citywalk.coupon.domain.CouponInstanceEntity;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponInstanceMapper;
import com.citywalk.coupon.mapper.CouponOrderMapper;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.coupon.messaging.CouponClaimProducer;
import com.citywalk.coupon.messaging.CouponClaimedMessage;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.platform.common.id.IdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 券服务:v1 与 v2 双实现共存,citywalk.coupon.mode 一键切换(ADR-0007)。
 *
 * v1(CouponPersistence#claimV1):DB 行扣 + 同步落库。热点行锁天花板就是它的存在意义——压测基线。
 *    写入放在落库类里、由本类跨 Bean 调用:事务要经过 Spring 代理才生效,同类内部调用会绕过代理。
 * v2(claimV2):Redis Lua 原子预扣(库存+限领一个脚本) → Kafka 异步落库,
 *              Kafka 不可用时同步落库兜底;Redis 不可用时整体降级回 v1。
 * 面试叙事:先压 v1 拿到 QPS/P99/锁等待数据,再切 v2 同条件对比——「先有问题,后有方案」。
 */
@Slf4j
@Service
public class CouponService {

    private final CouponTemplateMapper templateMapper;
    private final CouponOrderMapper orderMapper;
    private final CouponInstanceMapper instanceMapper;
    private final CouponPersistence persistence;
    private final RedisCouponStock redisStock;
    private final ObjectProvider<CouponClaimProducer> producerProvider;
    private final CouponProperties props;

    public CouponService(CouponTemplateMapper templateMapper,
                         CouponOrderMapper orderMapper,
                         CouponInstanceMapper instanceMapper,
                         CouponPersistence persistence,
                         RedisCouponStock redisStock,
                         ObjectProvider<CouponClaimProducer> producerProvider,
                         CouponProperties props) {
        this.templateMapper = templateMapper;
        this.orderMapper = orderMapper;
        this.instanceMapper = instanceMapper;
        this.persistence = persistence;
        this.redisStock = redisStock;
        this.producerProvider = producerProvider;
        this.props = props;
    }

    public long createTemplate(CouponTemplateEntity template) {
        if (template.getPerUser() == null) {
            template.setPerUser(1);
        }
        if (template.getIssuedStock() == null) {
            template.setIssuedStock(0);
        }
        if (template.getStatus() == null) {
            template.setStatus(1);
        }
        templateMapper.insert(template);
        // 创建即预热,抢券开始的瞬间不需要再等 warmup
        redisStock.warmup(template.getTemplateId(),
                template.getTotalStock() - template.getIssuedStock());
        return template.getTemplateId();
    }

    public List<CouponTemplateEntity> listTemplates(int page, int size) {
        return templateMapper.selectList(new LambdaQueryWrapper<CouponTemplateEntity>()
                .orderByDesc(CouponTemplateEntity::getTemplateId)
                .last("LIMIT " + size + " OFFSET " + Math.max(0, (page - 1) * size)));
    }

    public CouponTemplateEntity getTemplate(long templateId) {
        CouponTemplateEntity t = templateMapper.selectById(templateId);
        if (t == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "券模板不存在");
        }
        return t;
    }

    /** 领券入口:公共校验后按 mode 分流;v2 基础设施故障自动降级 v1 */
    public long claim(long uid, long templateId) {
        CouponTemplateEntity template = getTemplate(templateId);
        checkTimeWindow(template);

        if ("redis".equals(props.mode())) {
            try {
                return claimV2(template, uid);
            } catch (BizException e) {
                throw e; // 售罄/超限是业务结果,不是故障,不降级
            } catch (Exception e) {
                log.warn("v2 不可用,降级 v1 DB 直扣 template={}: {}", templateId, e.getMessage());
            }
        }
        // 经注入的 Bean 调用才走事务代理;写成本类内部方法会让 v1 的事务失效
        return persistence.claimV1(template, uid);
    }

    /**
     * v2:Redis Lua 预扣 + Kafka 异步落库。
     * 请求线程的写操作只有 Redis(单线程串行,无行锁)——QPS 提升的来源。
     */
    private long claimV2(CouponTemplateEntity template, long uid) {
        long templateId = template.getTemplateId();
        RedisCouponStock.ClaimResult r = redisStock.tryClaim(
                templateId, uid, template.getPerUser());
        if (r == RedisCouponStock.ClaimResult.NOT_WARMED) {
            // 首次访问/对账前 key 缺失:用 DB 值预热后重试一次
            redisStock.warmup(templateId, template.getTotalStock() - template.getIssuedStock());
            r = redisStock.tryClaim(templateId, uid, template.getPerUser());
        }
        switch (r) {
            case SOLD_OUT -> throw new BizException("已抢完");
            case OVER_LIMIT -> throw new BizException("超出每人限领数量");
            case FAILED -> throw new IllegalStateException("redis unavailable");
            default -> { /* OK,继续 */ }
        }

        // 订单号埋 uid 基因:分库分表的路由键从第一天就存在(docs/04 §3.1)
        long orderId = IdGenerator.nextOrderId(uid);
        CouponClaimedMessage msg = toMessage(template, uid, orderId);

        CouponClaimProducer producer = producerProvider.getIfAvailable();
        if (producer == null || !producer.send(msg)) {
            // Kafka 不可用:同步落库兜底。不丢单优先于极限吞吐。
            persistence.persistClaimed(msg);
        }
        log.debug("v2 领券 uid={} template={} orderId={}", uid, templateId, orderId);
        return orderId;
    }

    /**
     * 核销(docs/03 §2.5):券码 + 门店 + 状态三重校验,CAS 更新防并发双花。
     * 重复核销/过期/门店不符都以明确业务错误返回——核销方(商户)需要知道失败原因。
     */
    @Transactional
    public long verify(long poiId, String verifyCode) {
        CouponInstanceEntity ins = instanceMapper.selectOne(
                new LambdaQueryWrapper<CouponInstanceEntity>()
                        .eq(CouponInstanceEntity::getVerifyCode, verifyCode));
        if (ins == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "券码无效");
        }
        if (!Objects.equals(ins.getPoiId(), poiId)) {
            throw new BizException("该券不能在此门店使用");
        }
        if (ins.getStatus() != CouponInstanceEntity.STATUS_ISSUED) {
            throw new BizException("券已核销或已失效");
        }
        if (ins.getExpireAt() != null && ins.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BizException("券已过期");
        }

        int updated = instanceMapper.markVerified(ins.getCouponId());
        if (updated == 0) {
            // 两个并发请求同券核销,只有一个能过 CAS
            throw new BizException("核销冲突,请勿重复操作");
        }
        orderMapper.completeOrder(ins.getOrderId());
        return ins.getCouponId();
    }

    private void checkTimeWindow(CouponTemplateEntity template) {
        LocalDateTime now = LocalDateTime.now();
        if (template.getBeginAt() != null && now.isBefore(template.getBeginAt())) {
            throw new BizException("活动未开始");
        }
        if (template.getEndAt() != null && now.isAfter(template.getEndAt())) {
            throw new BizException("活动已结束");
        }
    }

    /**
     * 模板快照:金额/有效期在领券时刻定格,防模板后续改价影响已发券。
     * v2 把它当 Kafka 消息发出去,v1 直扣也拿它组装订单和券实例。
     */
    static CouponClaimedMessage toMessage(CouponTemplateEntity template, long uid, long orderId) {
        return new CouponClaimedMessage(
                orderId, uid, template.getTemplateId(), template.getPoiId(),
                template.getDiscount() == null ? 0 : template.getDiscount(),
                System.currentTimeMillis(),
                template.getEndAt() == null ? null
                        : template.getEndAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
    }

    public static String genVerifyCode() {
        return String.format("%016x", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
    }
}
