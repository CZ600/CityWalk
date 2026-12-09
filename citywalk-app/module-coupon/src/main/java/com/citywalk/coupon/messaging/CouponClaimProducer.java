package com.citywalk.coupon.messaging;

import com.citywalk.coupon.config.CouponProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * 领券事件生产者。
 *
 * 面试点:send() 内同步 get(timeout) 而不是 fire-and-forget——
 * 拿到确认才知道要不要走同步落库兜底,「不丢单」优先于「极限吞吐」。
 * 代价是请求线程多等一次 broker ACK(内网 ~1ms),换来失败路径的确定性。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "citywalk.coupon.kafka-enabled", havingValue = "true", matchIfMissing = true)
public class CouponClaimProducer {

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final CouponProperties props;

    @Autowired
    public CouponClaimProducer(KafkaTemplate<String, String> kafka,
                               ObjectMapper objectMapper,
                               CouponProperties props) {
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /** @return true=已进 Kafka;false=发送失败,调用方需同步落库兜底 */
    public boolean send(CouponClaimedMessage msg) {
        try {
            String payload = objectMapper.writeValueAsString(msg);
            kafka.send(props.topic(), String.valueOf(msg.orderId()), payload)
                    .get(props.producerTimeoutMs(), TimeUnit.MILLISECONDS);
            return true;
        } catch (JsonProcessingException e) {
            // 序列化失败是代码 bug,不重试,直接兜底落库
            log.error("领券事件序列化失败 orderId={}", msg.orderId(), e);
            return false;
        } catch (Exception e) {
            log.warn("Kafka 发送失败,转同步落库 orderId={}: {}", msg.orderId(), e.getMessage());
            return false;
        }
    }
}
