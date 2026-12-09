package com.citywalk.coupon.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 券模块开关(面试叙事的「开关」载体):
 * mode=db 是 v1(压测反面教材),mode=redis 是 v2(线上路径)。
 * 同一压测脚本打两种 mode,得到前后对比数据(docs/adr/0007)。
 */
@ConfigurationProperties(prefix = "citywalk.coupon")
public record CouponProperties(

        /** 领券实现:redis(v2,默认) | db(v1 基线) */
        @DefaultValue("redis") String mode,

        /** 领券事件 Topic */
        @DefaultValue("coupon-claimed") String topic,

        /** Kafka 收发开关(false 时 v2 直接同步落库,单机演示用) */
        @DefaultValue("true") boolean kafkaEnabled,

        /** 对账任务开关 */
        @DefaultValue("true") boolean reconcileEnabled,

        /** 生产者同步等待超时(ms),超时转同步落库兜底 */
        @DefaultValue("3000") long producerTimeoutMs,

        /** 对账周期(ms) */
        @DefaultValue("300000") long reconcileIntervalMs
) {
}
