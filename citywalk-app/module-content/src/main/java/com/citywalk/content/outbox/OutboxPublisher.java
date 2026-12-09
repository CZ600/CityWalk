package com.citywalk.content.outbox;

import com.citywalk.content.domain.OutboxEntity;
import com.citywalk.content.mapper.OutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Outbox 投递器(ADR-0006 的后半段):把 outbox 表里的事务性事件搬到 Kafka。
 *
 * 语义:at-least-once——Kafka ACK 前宕机会重投,消费方(ES 同步)按
 * contentId 幂等索引(PUT /content/_doc/{id} 天然幂等),重复投递无害。
 *
 * 每轮:SKIP LOCKED 锁一批 → 逐条投递 → 成功标 published / 失败计数,
 * 重试超过上限转死信(status=2),留给人查——「自动重试有界,兜底有人」。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "citywalk.content.kafka-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    static final int BATCH_SIZE = 100;
    static final int MAX_RETRY = 5;
    private static final long SEND_TIMEOUT_MS = 1000;

    private final OutboxMapper outboxMapper;
    private final KafkaTemplate<String, String> kafka;

    @Scheduled(fixedDelay = 1000, initialDelay = 5000)
    @Transactional
    public void deliverPending() {
        List<OutboxEntity> batch = outboxMapper.lockPending(BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }
        int ok = 0;
        for (OutboxEntity event : batch) {
            try {
                kafka.send(event.getTopic(), event.getEventKey(), event.getPayload())
                        .get(SEND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                outboxMapper.markPublished(event.getEventId());
                ok++;
            } catch (Exception e) {
                outboxMapper.markFailed(event.getEventId(), MAX_RETRY);
                log.warn("outbox 投递失败 eventId={} key={} 下轮重试: {}",
                        event.getEventId(), event.getEventKey(), e.getMessage());
            }
        }
        log.debug("outbox 本轮投递 {}/{} 条", ok, batch.size());
    }
}
