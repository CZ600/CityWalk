package com.citywalk.coupon.messaging;

import com.citywalk.coupon.service.CouponPersistence;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 消费者幂等语义测试:重复消息 ACK、毒丸消息跳过、正常消息落库。
 * Kafka 重投不可避免的场景(at-least-once),消费端必须自己幂等。
 */
@ExtendWith(MockitoExtension.class)
class CouponClaimConsumerTest {

    @Mock
    private CouponPersistence persistence;

    private CouponClaimConsumer consumer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        consumer = new CouponClaimConsumer(persistence, objectMapper);
    }

    @Test
    @DisplayName("正常消息:JSON 反序列化后落库,字段无丢失")
    void consumeOk() {
        String payload = """
                {"orderId":123,"uid":42,"templateId":1,"poiId":100,
                 "amount":500,"createdAt":1730000000000,"expireAt":1730000123000}
                """;

        consumer.onClaimed(payload);

        verify(persistence).persistClaimed(argThat(m ->
                m.orderId() == 123 && m.uid() == 42 && m.templateId() == 1
                        && m.poiId() == 100 && m.amount() == 500
                        && m.expireAt() == 1730000123000L));
    }

    @Test
    @DisplayName("重复消费:DuplicateKeyException 被吞掉,相当于幂等 ACK")
    void consumeDuplicateIsIdempotent() {
        doThrow(new DuplicateKeyException("dup")).when(persistence).persistClaimed(any());

        assertThatCode(() -> consumer.onClaimed(
                "{\"orderId\":123,\"uid\":42,\"templateId\":1,\"poiId\":100,\"amount\":500}"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("毒丸消息:JSON 解析失败记日志跳过,不阻塞分区")
    void consumePoisonPillSkipped() {
        consumer.onClaimed("not-a-json{{{");

        verify(persistence, never()).persistClaimed(any());
    }
}
