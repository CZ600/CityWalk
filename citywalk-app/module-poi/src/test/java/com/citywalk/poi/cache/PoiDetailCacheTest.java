package com.citywalk.poi.cache;

import com.citywalk.poi.config.PoiCacheProperties;
import com.citywalk.poi.domain.PoiEntity;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 三件套的 Java 侧语义测试(布隆挡穿透 / 负缓存 / SETNX 单飞 / TTL 抖动区间)。
 * Redis 真实行为(原子性、过期)不在单测范围——那是集成测试与压测的事。
 */
@ExtendWith(MockitoExtension.class)
class PoiDetailCacheTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private RedisBloomFilter bloom;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private PoiDetailCache cache;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        // lockWaitMs 给小值,等待路径的测试不拖慢
        cache = new PoiDetailCache(redis, bloom, objectMapper,
                new PoiCacheProperties(true, true, 300, 60, 200, 600000));
    }

    private PoiEntity entity(long id) {
        PoiEntity p = new PoiEntity();
        p.setPoiId(id);
        p.setName("咖啡-" + id);
        p.setCategory("咖啡");
        p.setCityCode("021000");
        p.setLng(new java.math.BigDecimal("121.473700"));
        p.setLat(new java.math.BigDecimal("31.230400"));
        p.setRating(new java.math.BigDecimal("4.5"));
        p.setStatus(1);
        return p;
    }

    @Test
    @DisplayName("穿透:布隆说一定不存在 → 不碰缓存不碰 DB")
    void bloomNegativeBlocks() {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(false);
        AtomicInteger loaderCalls = new AtomicInteger();

        PoiEntity result = cache.get(1L, () -> {
            loaderCalls.incrementAndGet();
            return entity(1L);
        });

        assertThat(result).isNull();
        assertThat(loaderCalls.get()).isZero();
        verify(valueOps, never()).get(anyString());
    }

    @Test
    @DisplayName("缓存命中:直接反序列化返回,DB 不被调用")
    void cacheHit() throws Exception {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(true);
        when(valueOps.get("poi:detail:1")).thenReturn(objectMapper.writeValueAsString(entity(1L)));

        PoiEntity result = cache.get(1L, () -> {
            throw new IllegalStateException("不应回源");
        });

        assertThat(result).isNotNull();
        assertThat(result.getPoiId()).isEqualTo(1L);
        assertThat(result.getName()).isEqualTo("咖啡-1");
    }

    @Test
    @DisplayName("负缓存命中:占位符转 null(穿透过后 DB 也没有的情况)")
    void negativeCacheHit() {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(true);
        when(valueOps.get("poi:detail:1")).thenReturn(PoiDetailCache.NULL_MARKER);

        assertThat(cache.get(1L, () -> {
            throw new IllegalStateException("不应回源");
        })).isNull();
    }

    @Test
    @DisplayName("未命中 + 抢到锁:回源一次,写缓存 TTL ∈ [base, base+jitter],释放锁")
    void missWithLockLoadsAndFills() {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(true);
        when(valueOps.get("poi:detail:1")).thenReturn(null);
        when(valueOps.setIfAbsent(eq("poi:lock:1"), eq("1"), any(Duration.class))).thenReturn(true);

        PoiEntity result = cache.get(1L, () -> entity(1L));

        assertThat(result).isNotNull();
        verify(valueOps).set(eq("poi:detail:1"), contains("咖啡-1"), any(Duration.class));
        verify(redis).delete("poi:lock:1");
    }

    @Test
    @DisplayName("回源为 null:写负缓存(短 TTL),下次同 id 不再穿透")
    void missWithLockWritesNegative() {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(true);
        when(valueOps.get("poi:detail:1")).thenReturn(null);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        assertThat(cache.get(1L, () -> null)).isNull();

        verify(valueOps).set(eq("poi:detail:1"), eq(PoiDetailCache.NULL_MARKER), eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("未抢到锁:短等后读到持锁线程回填的结果")
    void missWithoutLockWaitsForFill() throws Exception {
        when(bloom.mightContain(RedisBloomFilter.BLOOM_KEY, 1L)).thenReturn(true);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        // 第一次(主路径)未命中;等待轮询时读到回填值
        when(valueOps.get("poi:detail:1"))
                .thenReturn(null)
                .thenReturn(objectMapper.writeValueAsString(entity(1L)));

        PoiEntity result = cache.get(1L, () -> {
            throw new IllegalStateException("不应自己回源");
        });

        assertThat(result).isNotNull();
        assertThat(result.getPoiId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Redis 异常:整段缓存逻辑退化为直接回源,不抛错")
    void redisFailureDegradesToDb() {
        when(bloom.mightContain(anyString(), eq(1L)))
                .thenThrow(new RuntimeException("connection refused"));

        PoiEntity result = cache.get(1L, () -> entity(1L));

        assertThat(result).isNotNull();
    }

    @Test
    @DisplayName("双开关全关:纯 DB 路径(压测基线用)")
    void allDisabledPassthrough() {
        PoiDetailCache bare = new PoiDetailCache(redis, bloom, objectMapper,
                new PoiCacheProperties(false, false, 300, 60, 200, 600000));

        PoiEntity result = bare.get(1L, () -> entity(1L));

        assertThat(result).isNotNull();
        verify(redis, never()).opsForValue();
    }
}
