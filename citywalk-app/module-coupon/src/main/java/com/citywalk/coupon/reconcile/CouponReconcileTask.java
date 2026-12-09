package com.citywalk.coupon.reconcile;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.coupon.service.RedisCouponStock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 库存对账任务(ADR-0007 最后一块拼图):周期核对 Redis 与 DB,回答
 * 「Kafka 丢了多少、Redis 丢了多少」。
 *
 * 对账规则(谁为准看数据流向):
 *   Redis 剩余 < DB 剩余 → DB 落后(Kafka 滞后/消费失败),以 Redis 为准回补 DB。
 *     Redis 扣减是逐笔真实的,DB 只是异步投影;投影落后就追平投影。
 *   Redis 剩余 > DB 剩余 → Redis 曾被误重置/清空,或 v1 降级路径直写了 DB。
 *     DB 是持久账本,以 DB 为准修正 Redis(用户限领计数 ucnt 未清,不会因此超发)。
 *   Redis 无 key      → 首次预热。
 *
 * 面试点:异步链路的尽头必须有一致性兜底,否则 P99 好看了,资损出现了。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "citywalk.coupon.reconcile-enabled", havingValue = "true", matchIfMissing = true)
public class CouponReconcileTask {

    private final CouponTemplateMapper templateMapper;
    private final RedisCouponStock redisStock;

    @Scheduled(fixedDelayString = "${citywalk.coupon.reconcile-interval-ms:300000}",
            initialDelayString = "${citywalk.coupon.reconcile-initial-delay-ms:60000}")
    public void reconcile() {
        List<CouponTemplateEntity> actives = templateMapper.selectList(
                new LambdaQueryWrapper<CouponTemplateEntity>()
                        .eq(CouponTemplateEntity::getStatus, 1)
                        .orderByAsc(CouponTemplateEntity::getTemplateId));
        if (actives.isEmpty()) {
            return;
        }
        int drift = 0;
        for (CouponTemplateEntity t : actives) {
            if (reconcileOne(t)) {
                drift++;
            }
        }
        if (drift > 0) {
            log.warn("对账完成:检查 {} 个模板,发现并修正 {} 个漂移", actives.size(), drift);
        } else {
            log.debug("对账完成:检查 {} 个模板,全部一致", actives.size());
        }
    }

    /** @return true 表示发现并修正了漂移 */
    private boolean reconcileOne(CouponTemplateEntity t) {
        long templateId = t.getTemplateId();
        long dbRemaining = t.getTotalStock() - t.getIssuedStock();
        Long redisRemaining = redisStock.remaining(templateId);

        if (redisRemaining == null) {
            redisStock.warmup(templateId, dbRemaining);
            log.info("对账:库存 key 缺失,已预热 template={} remaining={}", templateId, dbRemaining);
            return false;
        }
        if (redisRemaining == dbRemaining) {
            return false;
        }
        if (redisRemaining < dbRemaining) {
            long expectedIssued = t.getTotalStock() - redisRemaining;
            templateMapper.alignIssued(templateId, expectedIssued);
            log.warn("对账:DB 落后于 Redis,回补 template={} issued {} -> {}",
                    templateId, t.getIssuedStock(), expectedIssued);
        } else {
            redisStock.forceSet(templateId, dbRemaining);
            log.warn("对账:Redis 库存高于 DB(疑似被重置或 v1 降级直写),按 DB 修正 template={} remaining {} -> {}",
                    templateId, redisRemaining, dbRemaining);
        }
        return true;
    }
}
