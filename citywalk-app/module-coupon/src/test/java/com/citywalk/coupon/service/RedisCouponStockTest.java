package com.citywalk.coupon.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Lua 返回码 → ClaimResult 的映射逻辑测试(无需真实 Redis)。
 * 脚本本身的原子性由 Redis 单线程保证,这里验证的是 Java 侧的分支覆盖。
 */
@ExtendWith(MockitoExtension.class)
class RedisCouponStockTest {

    @Mock
    private StringRedisTemplate redis;

    private RedisCouponStock stock;

    @BeforeEach
    void setUp() {
        stock = new RedisCouponStock(redis);
    }

    private void mockScriptReturn(Long value) {
        when(redis.execute(any(RedisScript.class), anyList(), eq("1"), eq("42")))
                .thenReturn(value);
    }

    @Test
    @DisplayName("返回 >=0:预扣成功")
    void claimOk() {
        mockScriptReturn(99L);
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.OK);
    }

    @Test
    @DisplayName("返回 -1:售罄")
    void claimSoldOut() {
        mockScriptReturn(-1L);
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.SOLD_OUT);
    }

    @Test
    @DisplayName("返回 -2:超出限领")
    void claimOverLimit() {
        mockScriptReturn(-2L);
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.OVER_LIMIT);
    }

    @Test
    @DisplayName("返回 -3:库存未预热")
    void claimNotWarmed() {
        mockScriptReturn(-3L);
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.NOT_WARMED);
    }

    @Test
    @DisplayName("Lua 返回 null:视为失败,调用方走降级")
    void claimNullResult() {
        mockScriptReturn(null);
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.FAILED);
    }

    @Test
    @DisplayName("Redis 抛异常:不向上传播,返回 FAILED")
    void claimRedisDown() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("1"), eq("42")))
                .thenThrow(new RuntimeException("connection refused"));
        assertThat(stock.tryClaim(1L, 42L, 1)).isEqualTo(RedisCouponStock.ClaimResult.FAILED);
    }

    @Test
    @DisplayName("key 布局:库存/名单/用户计数三把 key 按 templateId 与 uid 隔离")
    void keyLayout() {
        assertThat(RedisCouponStock.stockKey(7L)).isEqualTo("coupon:stock:7");
        assertThat(RedisCouponStock.claimantsKey(7L)).isEqualTo("coupon:claimants:7");
        assertThat(RedisCouponStock.ucntKey(7L, 42L)).isEqualTo("coupon:ucnt:7:42");
    }
}
