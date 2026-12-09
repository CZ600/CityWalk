package com.citywalk.feed.cache;

import com.citywalk.feed.config.FeedProperties;
import com.citywalk.feed.rank.RankService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NearbyResultCacheTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private NearbyResultCache cache;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        cache = new NearbyResultCache(redis, objectMapper,
                new FeedProperties(true, 30, 10, 200));
    }

    private static RankService.RankedItem item(long id, double score) {
        return new RankService.RankedItem(new RankService.Candidate(
                id, "咖啡-" + id, "咖啡", 4.5, 30, 250.0 + id, 121.47, 31.23), score);
    }

    @Test
    @DisplayName("网格化 key:±50m 内同网格、半径同档的用户共享缓存")
    void keyGriding() {
        String a = NearbyResultCache.buildKey(121.47371, 31.23041, 1.5, 20);
        String b = NearbyResultCache.buildKey(121.47374, 31.23044, 1.52, 20);
        String far = NearbyResultCache.buildKey(121.48, 31.24, 1.5, 20);
        assertThat(a).isEqualTo(b);
        assertThat(a).isNotEqualTo(far);
        // 半径档不同 → 不同 key
        assertThat(NearbyResultCache.buildKey(121.4737, 31.2304, 1.0, 20))
                .isNotEqualTo(NearbyResultCache.buildKey(121.4737, 31.2304, 1.3, 20));
    }

    @Test
    @DisplayName("缓存命中:JSON 往返无损,DB/召回链路不触发")
    void cacheHitRoundTrip() throws Exception {
        String key = NearbyResultCache.buildKey(121.4737, 31.2304, 1.5, 20);
        List<RankService.RankedItem> expected = List.of(item(1, 0.9), item(2, 0.5));
        when(valueOps.get(key)).thenReturn(objectMapper.writeValueAsString(expected));

        List<RankService.RankedItem> result = cache.getOrLoad(key, () -> {
            throw new IllegalStateException("不应重算");
        });

        assertThat(result).hasSize(2);
        assertThat(result.get(0).candidate().poiId()).isEqualTo(1L);
        assertThat(result.get(0).score()).isEqualTo(0.9);
    }

    @Test
    @DisplayName("未命中 + 抢到锁:重算一次并写缓存(TTL 含抖动)")
    void missWithLockFills() {
        String key = NearbyResultCache.buildKey(121.4737, 31.2304, 1.5, 20);
        when(valueOps.get(key)).thenReturn(null);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        List<RankService.RankedItem> result = cache.getOrLoad(key, () -> List.of(item(1, 0.9)));

        assertThat(result).hasSize(1);
        verify(valueOps).set(eq(key), contains("咖啡-1"), any(Duration.class));
    }

    @Test
    @DisplayName("空结果也缓存(负缓存):无人区坐标不反复穿透")
    void emptyResultAlsoCached() {
        String key = NearbyResultCache.buildKey(130.0, 40.0, 1.5, 20);
        when(valueOps.get(key)).thenReturn(null);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        List<RankService.RankedItem> result = cache.getOrLoad(key, List::of);

        assertThat(result).isEmpty();
        verify(valueOps).set(eq(key), eq("[]"), any(Duration.class));
    }

    @Test
    @DisplayName("Redis 异常:直接重算,feed 不因缓存故障 404")
    void redisFailureFallsBackToCompute() {
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("connection refused"));

        List<RankService.RankedItem> result = cache.getOrLoad("feed:nearby:x", () -> List.of(item(7, 1.0)));

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("开关关闭:纯重算路径(压测基线)")
    void disabledPassthrough() {
        NearbyResultCache bare = new NearbyResultCache(redis, objectMapper,
                new FeedProperties(false, 30, 10, 200));

        List<RankService.RankedItem> result = bare.getOrLoad("feed:nearby:x", () -> List.of(item(7, 1.0)));

        assertThat(result).hasSize(1);
        verify(redis, never()).opsForValue();
    }
}
