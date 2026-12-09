package com.citywalk.coupon.messaging;

import com.citywalk.coupon.service.CouponPersistence;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 领券事件消费者:异步把 Redis 预扣结果落到 MySQL。
 *
 * 请求线程只做「Redis Lua + Kafka send」,DB 写入全部搬到这里——
 * 这是 v2 压测提升的直接来源:热点从 MySQL 行锁变成 Redis 单线程 + Kafka 顺序写。
 *
 * 异常语义:
 *   JSON 解析失败  → 代码 bug,记日志跳过(不重投毒丸)
 *   DuplicateKey   → 幂等命中,直接 ACK
 *   其他 DB 异常   → 抛出,容器默认错误处理重试;重试耗尽后由对账任务兜底校正
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "citywalk.coupon.kafka-enabled", havingValue = "true", matchIfMissing = true)
public class CouponClaimConsumer {

    private final CouponPersistence persistence;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${citywalk.coupon.topic:coupon-claimed}", groupId = "coupon-persist")
    public void onClaimed(String payload) {
        CouponClaimedMessage msg;
        try {
            msg = objectMapper.readValue(payload, CouponClaimedMessage.class);
        } catch (Exception e) {
            log.error("领券消息解析失败,跳过(毒丸保护): {}", payload, e);
            return;
        }
        try {
            persistence.persistClaimed(msg);
        } catch (DuplicateKeyException e) {
            log.info("重复消费,幂等跳过 orderId={}", msg.orderId());
        }
        // 其他异常继续上抛 → 容器重试
    }
}
