package com.citywalk.feed.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 附近流缓存开关(W3)。feed 是读多写多的高频路径,TTL 取短值(30s),
 *  freshness 优先;对比压测用 cache-enabled=false 回到裸链路。
 */
@ConfigurationProperties(prefix = "citywalk.feed")
public record FeedProperties(

        /** 结果缓存总开关 */
        @DefaultValue("true") boolean cacheEnabled,

        /** 基础 TTL(秒) */
        @DefaultValue("30") long ttlSeconds,

        /** TTL 抖动上限(秒),防同一时刻批量过期(雪崩) */
        @DefaultValue("10") long ttlJitterSeconds,

        /** 等待持锁线程回填的最长时间(ms) */
        @DefaultValue("300") long lockWaitMs
) {
}
