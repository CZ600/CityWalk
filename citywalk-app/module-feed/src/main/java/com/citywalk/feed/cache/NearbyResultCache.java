package com.citywalk.feed.cache;

import com.citywalk.feed.config.FeedProperties;
import com.citywalk.feed.rank.RankService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 附近流结果缓存(W3 三件套的 feed 侧落点)。
 *
 * key 网格化:经纬度取 3 位小数(~100m 网格)、半径取 0.5km 档——
 * 把连续坐标空间离散成有限 key,才有命中率可言。
 *
 * 击穿:同一网格过期瞬间,SETNX 抢锁单飞重建,其余线程短等。
 * 雪崩:每个 key 的 TTL 加随机抖动,重建波峰被摊平。
 * 穿透:无人区/海面坐标天然高频同 key,空结果也缓存(负缓存),挡住对 DB 的无效放大。
 *
 * 降级:Redis 异常直接重算——feed 可以慢,不能 404。
 */
@Slf4j
@Component
public class NearbyResultCache {

    private static final TypeReference<List<RankService.RankedItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final FeedProperties props;

    public NearbyResultCache(StringRedisTemplate redis,
                             ObjectMapper objectMapper,
                             FeedProperties props) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /** 网格化缓存 key:同网格(±50m)同半径档的用户共享一份结果 */
    public static String buildKey(double lng, double lat, double radiusKm, int limit) {
        long lngCell = Math.round(lng * 1000);
        long latCell = Math.round(lat * 1000);
        int radiusBucket = (int) Math.round(radiusKm * 2);
        return "feed:nearby:" + lngCell + ":" + latCell + ":" + radiusBucket + ":" + limit;
    }

    public List<RankService.RankedItem> getOrLoad(String key, Supplier<List<RankService.RankedItem>> loader) {
        if (!props.cacheEnabled()) {
            return loader.get();
        }
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return decode(cached);
            }
            Boolean locked = redis.opsForValue().setIfAbsent(lockKey(key), "1", Duration.ofSeconds(2));
            if (Boolean.TRUE.equals(locked)) {
                try {
                    List<RankService.RankedItem> loaded = loader.get();
                    put(key, loaded);
                    return loaded;
                } finally {
                    redis.delete(lockKey(key));
                }
            }
            return waitForFill(key, loader);
        } catch (Exception e) {
            log.warn("feed 缓存路径异常,直接重算: {}", e.getMessage());
            return loader.get();
        }
    }

    private void put(String key, List<RankService.RankedItem> items) {
        try {
            // 空结果同样缓存(负缓存):无人区坐标反复打进来不会穿透到 DB
            redis.opsForValue().set(key, objectMapper.writeValueAsString(items), jitteredTtl());
        } catch (Exception e) {
            log.warn("feed 缓存写入失败: {}", e.getMessage());
        }
    }

    private List<RankService.RankedItem> waitForFill(String key, Supplier<List<RankService.RankedItem>> loader) {
        long deadline = System.currentTimeMillis() + props.lockWaitMs();
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return loader.get();
            }
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return decode(cached);
            }
        }
        log.debug("等待 feed 回填超时,直接重算 key={}", key);
        return loader.get();
    }

    private List<RankService.RankedItem> decode(String cached) {
        try {
            return objectMapper.readValue(cached, ITEM_LIST);
        } catch (Exception e) {
            log.warn("feed 缓存反序列化失败,视为未命中: {}", e.getMessage());
            return List.of();
        }
    }

    private Duration jitteredTtl() {
        long jitter = props.ttlJitterSeconds() > 0
                ? ThreadLocalRandom.current().nextLong(props.ttlJitterSeconds())
                : 0;
        return Duration.ofSeconds(props.ttlSeconds() + jitter);
    }

    static String lockKey(String key) {
        return "feed:lock:" + key;
    }
}
