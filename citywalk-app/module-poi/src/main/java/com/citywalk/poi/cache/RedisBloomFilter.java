package com.citywalk.poi.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Redis Bitmap 布隆过滤器(防缓存穿透,W3)。
 *
 * 设计取舍:
 *   - 位图放 Redis 而不是 JVM:多实例共享一份,重建也不用广播。
 *   - 双重散列(double hashing)只算一次 SHA-256,推导 k 个位置:idx_i = (h1 + i*h2) % m。
 *   - m 默认 1000 万位(≈1.25MB),百万级 POI + k=3 时误判率约 1.7%——
 *     误判的代价只是白查一次 DB(布隆说「可能有」),不会挡真数据。
 * 命中语义:返回 false = 一定不存在(直接 404);返回 true = 可能存在(走缓存/DB)。
 */
@Slf4j
@Component
public class RedisBloomFilter {

    /** 活跃位图 key(重建走 staging + RENAME 原子换) */
    public static final String BLOOM_KEY = "poi:bloom";
    static final String STAGING_KEY = BLOOM_KEY + ":staging";
    private static final int BITS = 10_000_000;
    private static final int K = 3;

    private final StringRedisTemplate redis;

    public RedisBloomFilter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void add(String key, long id) {
        for (long p : positions(id)) {
            redis.opsForValue().setBit(key, p, true);
        }
    }

    public boolean mightContain(String key, long id) {
        for (long p : positions(id)) {
            Boolean bit = redis.opsForValue().getBit(key, p);
            if (!Boolean.TRUE.equals(bit)) {
                return false; // 任何一个位为 0,一定不存在
            }
        }
        return true;
    }

    /** 重建时原子换位图:staging 内容搬入活跃 key */
    public boolean swapStaging() {
        try {
            redis.rename(STAGING_KEY, BLOOM_KEY);
            return true;
        } catch (Exception e) {
            log.warn("布隆过滤器换名失败(staging 可能不存在): {}", e.getMessage());
            return false;
        }
    }

    public String stagingKey() {
        return STAGING_KEY;
    }

    /** 双重散列:SHA-256 的前 16 字节拆成两个 64bit,推导 K 个位下标 */
    private static long[] positions(long id) {
        byte[] digest = sha256(Long.toString(id));
        long h1 = leLong(digest, 0);
        long h2 = leLong(digest, 8) | 1; // 奇数化,保证步进非零
        long[] pos = new long[K];
        for (int i = 0; i < K; i++) {
            pos[i] = Math.floorMod(h1 + (long) i * h2, BITS);
        }
        return pos;
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long leLong(byte[] b, int off) {
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (b[off + i] & 0xFF);
        }
        return v;
    }
}
