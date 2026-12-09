package com.citywalk.coupon.service;

import com.citywalk.coupon.domain.CouponInstanceEntity;
import com.citywalk.coupon.domain.CouponOrderEntity;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponInstanceMapper;
import com.citywalk.coupon.mapper.CouponOrderMapper;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.coupon.messaging.CouponClaimedMessage;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.id.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 领券落库(v1 直扣、Kafka 消费者、同步兜底共用的唯一持久化入口)。
 *
 * 事务边界统一放在这个类里:两个写入方法都由其他 Bean 调用,经过 Spring 代理,事务才会开启。
 * 同类自调用走原始对象、绕过代理——v1 的写入原先在 CouponService 里被 claim() 内部调用,
 * 注解形同虚设,所以挪到这里(CouponV1TransactionTest 守住这一点)。
 *
 * 幂等设计:order_id / coupon 主键 + verify_code 唯一索引,重复消息时
 * insert 抛 DuplicateKeyException——消费端捕获后直接 ACK,不重试(docs/03 §2.5)。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponPersistence {

    private final CouponOrderMapper orderMapper;
    private final CouponInstanceMapper instanceMapper;
    private final CouponTemplateMapper templateMapper;

    /**
     * v1:数据库直扣 + 同步落库(反面教材,保留给压测做基线;也是 Redis 不可用时的降级实现)。
     * 单事务内:守卫式扣库存 → 插订单 → 插券实例。所有并发都排在
     * coupon_template 同一行的行锁后面,这就是压测时 QPS 掉底的原因。
     */
    @Transactional
    public long claimV1(CouponTemplateEntity template, long uid) {
        long templateId = template.getTemplateId();
        int updated = templateMapper.issueOne(templateId);
        if (updated == 0) {
            throw new BizException("已抢完");
        }

        // 订单号埋 uid 基因:分库分表的路由键从第一天就存在(docs/04 §3.1)
        long orderId = IdGenerator.nextOrderId(uid);
        insertOrderAndInstance(CouponService.toMessage(template, uid, orderId));

        log.info("v1 领券 uid={} template={} orderId={}", uid, templateId, orderId);
        return orderId;
    }

    /** 落一笔已预扣的券:订单 + 券实例 + 模板回写,单事务。重复消息抛 DuplicateKeyException */
    @Transactional
    public void persistClaimed(CouponClaimedMessage m) {
        CouponInstanceEntity ins = insertOrderAndInstance(m);

        // 复用 v1 的守卫式回写:issued_stock < total_stock,重放消息不会把 DB 库存扣成负数
        templateMapper.issueOne(m.templateId());

        log.debug("领券落库完成 orderId={} couponId={}", m.orderId(), ins.getCouponId());
    }

    /** 订单 + 券实例:v1 直扣与 v2 落库共用同一份组装,入参是领券时刻的模板快照 */
    private CouponInstanceEntity insertOrderAndInstance(CouponClaimedMessage m) {
        CouponOrderEntity order = new CouponOrderEntity();
        order.setOrderId(m.orderId());
        order.setUid(m.uid());
        order.setTemplateId(m.templateId());
        order.setPoiId(m.poiId());
        order.setAmount(m.amount());
        order.setStatus(1);
        order.setCreatedAt(LocalDateTime.now());
        orderMapper.insert(order);

        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(IdGenerator.nextId());
        ins.setOrderId(m.orderId());
        ins.setTemplateId(m.templateId());
        ins.setUid(m.uid());
        ins.setPoiId(m.poiId());
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode(CouponService.genVerifyCode());
        ins.setExpireAt(m.expireAt() == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(m.expireAt()), ZoneId.systemDefault()));
        instanceMapper.insert(ins);
        return ins;
    }
}
