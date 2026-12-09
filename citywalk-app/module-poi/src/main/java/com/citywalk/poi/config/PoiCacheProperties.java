package com.citywalk.poi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * POI 读路径缓存开关(W3)。压测对比用:cache-enabled=false 即回到裸 DB。
 */
@ConfigurationProperties(prefix = "citywalk.poi")
public record PoiCacheProperties(

        /** 布隆过滤器(防穿透):不存在 的 poiId 在 bloom 就被挡下 */
        @DefaultValue("true") boolean bloomEnabled,

        /** 详情缓存(防雪崩/击穿) */
        @DefaultValue("true") boolean cacheEnabled,

        /** 详情基础 TTL(秒) */
        @DefaultValue("300") long detailTtlSeconds,

        /** TTL 抖动上限(秒):实际 TTL = base + rand(0, jitter),错开过期时间防雪崩 */
        @DefaultValue("60") long ttlJitterSeconds,

        /** 等待持锁线程回填的最长时间(ms),超时直接回源换可用性 */
        @DefaultValue("500") long lockWaitMs,

        /** 布隆全量重建周期(ms) */
        @DefaultValue("600000") long bloomRebuildIntervalMs
) {
}
