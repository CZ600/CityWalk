package com.citywalk.content.outbox;

import com.citywalk.content.domain.OutboxEntity;
import com.citywalk.content.mapper.OutboxMapper;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 投递器语义测试:成功标 published / 失败计次,重试由下一轮扫表自然完成。
 * SKIP LOCKED 的并发正确性属于 SQL 层,由集成环境验证。
 */
@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxMapper outboxMapper;
    @Mock
    private KafkaTemplate<String, String> kafka;

    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new OutboxPublisher(outboxMapper, kafka);
    }

    private OutboxEntity event(long id) {
        OutboxEntity e = new OutboxEntity();
        e.setEventId(id);
        e.setTopic("content-events");
        e.setEventKey(String.valueOf(id));
        e.setPayload("{\"event\":\"content.online\",\"contentId\":" + id + "}");
        e.setStatus(OutboxEntity.STATUS_PENDING);
        return e;
    }

    private SendResult<String, String> okResult() {
        return new SendResult<>(null,
                new RecordMetadata(new TopicPartition("content-events", 0), 0L, 0L, 0L, 0L, 0, 0));
    }

    @Test
    @DisplayName("投递成功:标 published,不触发失败分支")
    void deliverOkMarksPublished() {
        when(outboxMapper.lockPending(100)).thenReturn(List.of(event(1L), event(2L)));
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(okResult()));

        publisher.deliverPending();

        verify(outboxMapper).markPublished(1L);
        verify(outboxMapper).markPublished(2L);
        verify(outboxMapper, never()).markFailed(anyLong(), anyInt());
    }

    @Test
    @DisplayName("投递失败:计数 +1,超过上限才转死信;本条不影响后续条目")
    void deliverFailMarksFailedAndContinues() {
        OutboxEntity bad = event(1L);
        OutboxEntity good = event(2L);
        when(outboxMapper.lockPending(100)).thenReturn(List.of(bad, good));
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        when(kafka.send(eq("content-events"), eq("1"), anyString())).thenReturn(failed);
        when(kafka.send(eq("content-events"), eq("2"), anyString()))
                .thenReturn(CompletableFuture.completedFuture(okResult()));

        publisher.deliverPending();

        verify(outboxMapper).markFailed(1L, OutboxPublisher.MAX_RETRY);
        verify(outboxMapper).markPublished(2L);
    }

    @Test
    @DisplayName("空批次:一次 Kafka 调用都不发")
    void emptyBatchNoop() {
        when(outboxMapper.lockPending(100)).thenReturn(List.of());

        publisher.deliverPending();

        verify(kafka, never()).send(anyString(), anyString(), anyString());
    }
}
