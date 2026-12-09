package com.citywalk.poi.cache;

import com.citywalk.poi.config.PoiCacheProperties;
import com.citywalk.poi.domain.PoiEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * POI 详情读缓存:穿透/击穿/雪崩三件套的落点(W3)。
 *
 *   穿透:布隆先挡「一定不存在」的 poiId;穿透布隆但 DB 也没有 → 写负缓存。
 *   击穿:热点 key 过期瞬间,SETNX 抢锁单飞回源,其余线程等锁结果,不放大到 DB。
 *   雪崩:TTL = base + 随机抖动,错开同一时刻批量过期。
 *
 * 降级语义:Redis 整体不可用时直接回源 DB——缓存挂了只损失性能,不损失可用性。
 */
@Slf4j
@Component
public class PoiDetailCache {

    static final String NULL_MARKER = "\u0000null"; // 负缓存占位,与任何合法 JSON 都不同
    private static final long NEGATIVE_TTL_SECONDS = 60;

    private final StringRedisTemplate redis;
    private final RedisBloomFilter bloom;
    private final ObjectMapper objectMapper;
    private final PoiCacheProperties props;

    public PoiDetailCache(StringRedisTemplate redis,
                          RedisBloomFilter bloom,
                          ObjectMapper objectMapper,
                          PoiCacheProperties props) {
        this.redis = redis;
        this.bloom = bloom;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /**
     * 读一个 POI:缓存/布隆/DB 三级。
     *
     * @param dbLoader DB 兜底加载器(返回 null 表示 DB 也没有)
     * @return POI 或 null(不存在);Redis 异常时退化为直接回源
     */
    public PoiEntity get(long poiId, Supplier<PoiEntity> dbLoader) {
        if (!props.cacheEnabled() && !props.bloomEnabled()) {
            return dbLoader.get();
        }
        try {
            // 1) 布隆:一定不存在 → 直接判无,不碰缓存不碰 DB
            if (props.bloomEnabled() && !bloom.mightContain(RedisBloomFilter.BLOOM_KEY, poiId)) {
                return null;
            }
            if (!props.cacheEnabled()) {
                return dbLoader.get();
            }

            // 2) 缓存命中(含负缓存)
            String cached = redis.opsForValue().get(detailKey(poiId));
            if (cached != null) {
                return decode(cached);
            }

            // 3) 击穿保护:抢到锁的线程回源,其余线程短等读结果
            Boolean locked = redis.opsForValue().setIfAbsent(
                    lockKey(poiId), "1", Duration.ofSeconds(3));
            if (Boolean.TRUE.equals(locked)) {
                try {
                    PoiEntity loaded = dbLoader.get();
                    put(poiId, loaded);
                    return loaded;
                } finally {
                    redis.delete(lockKey(poiId));
                }
            }
            return waitForFill(poiId, dbLoader);
        } catch (Exception e) {
            log.warn("POI 缓存路径异常,回源 DB poiId={}: {}", poiId, e.getMessage());
            return dbLoader.get();
        }
    }

    /** 新建 POI 时顺手把 id 加进布隆,下次点查不被误挡 */
    public void addToBloom(long poiId) {
        try {
            bloom.add(RedisBloomFilter.BLOOM_KEY, poiId);
        } catch (Exception e) {
            log.debug("布隆写入失败(可由重建任务补): {}", e.getMessage());
        }
    }

    private void put(long poiId, PoiEntity poi) {
        try {
            if (poi == null) {
                // 负缓存:防止同一个坏 id 反复穿透到 DB
                redis.opsForValue().set(detailKey(poiId), NULL_MARKER,
                        Duration.ofSeconds(NEGATIVE_TTL_SECONDS));
                return;
            }
            redis.opsForValue().set(detailKey(poiId), objectMapper.writeValueAsString(poi),
                    jitteredTtl());
        } catch (Exception e) {
            log.warn("POI 缓存写入失败 poiId={}: {}", poiId, e.getMessage());
        }
    }

    /** 未抢到锁:轮询等持锁线程回填;超时则自己回源(可用性优先于严格单飞) */
    private PoiEntity waitForFill(long poiId, Supplier<PoiEntity> dbLoader) {
        long deadline = System.currentTimeMillis() + props.lockWaitMs();
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return dbLoader.get();
            }
            String cached = redis.opsForValue().get(detailKey(poiId));
            if (cached != null) {
                return decode(cached);
            }
        }
        log.debug("等待回填超时,直接回源 poiId={}", poiId);
        return dbLoader.get();
    }

    private PoiEntity decode(String cached) {
        if (NULL_MARKER.equals(cached)) {
            return null;
        }
        try {
            return objectMapper.readValue(cached, PoiEntity.class);
        } catch (Exception e) {
            log.warn("POI 缓存反序列化失败,视为未命中: {}", e.getMessage());
            return null;
        }
    }

    private Duration jitteredTtl() {
        long jitter = props.ttlJitterSeconds() > 0
                ? ThreadLocalRandom.current().nextLong(props.ttlJitterSeconds())
                : 0;
        return Duration.ofSeconds(props.detailTtlSeconds() + jitter);
    }

    static String detailKey(long poiId) {
        return "poi:detail:" + poiId;
    }

    static String lockKey(long poiId) {
        return "poi:lock:" + poiId;
    }
}
