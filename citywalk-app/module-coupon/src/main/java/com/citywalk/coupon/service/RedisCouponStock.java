package com.citywalk.coupon.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Redis 库存预扣(v2 核心,ADR-0007)。
 *
 * key 设计(一个模板三把 key):
 *   coupon:stock:{tid}      剩余库存(整数,由 warmup 初始化)
 *   coupon:claimants:{tid}  已领用户名单(对账用)
 *   coupon:ucnt:{tid}:{uid} 单用户领取数(限领判断)
 *
 * 任何 Redis 异常都不向上抛,返回 FAILED 由调用方降级 v1——
 * Redis 挂不应导致领券不可用,只应导致性能退化(docs/06 §3 降级链)。
 */
@Slf4j
@Service
public class RedisCouponStock {

    public enum ClaimResult {OK, SOLD_OUT, OVER_LIMIT, NOT_WARMED, FAILED}

    /** Lua 返回码(与 resources/lua/coupon_claim.lua 对齐) */
    static final int CODE_SOLD_OUT = -1;
    static final int CODE_OVER_LIMIT = -2;
    static final int CODE_NOT_WARMED = -3;

    private static final DefaultRedisScript<Long> CLAIM_SCRIPT;

    static {
        CLAIM_SCRIPT = new DefaultRedisScript<>();
        CLAIM_SCRIPT.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/coupon_claim.lua")));
        CLAIM_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate redis;

    public RedisCouponStock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 原子预扣一次;perUser 为模板限领数 */
    public ClaimResult tryClaim(long templateId, long uid, int perUser) {
        try {
            Long r = redis.execute(CLAIM_SCRIPT,
                    List.of(stockKey(templateId), claimantsKey(templateId), ucntKey(templateId, uid)),
                    String.valueOf(perUser), String.valueOf(uid));
            if (r == null) {
                return ClaimResult.FAILED;
            }
            if (r >= 0) {
                return ClaimResult.OK;
            }
            return switch (r.intValue()) {
                case CODE_SOLD_OUT -> ClaimResult.SOLD_OUT;
                case CODE_OVER_LIMIT -> ClaimResult.OVER_LIMIT;
                case CODE_NOT_WARMED -> ClaimResult.NOT_WARMED;
                default -> ClaimResult.FAILED;
            };
        } catch (Exception e) {
            log.warn("Redis 预扣异常 template={} uid={}: {}", templateId, uid, e.getMessage());
            return ClaimResult.FAILED;
        }
    }

    /** 预热:用 DB 剩余库存初始化。SETNX 语义,并发预热不覆盖已扣减的值 */
    public boolean warmup(long templateId, long remaining) {
        try {
            boolean first = Boolean.TRUE.equals(
                    redis.opsForValue().setIfAbsent(stockKey(templateId), String.valueOf(remaining)));
            if (!first) {
                log.debug("库存 key 已存在,跳过预热 template={}", templateId);
            }
            return true;
        } catch (Exception e) {
            log.warn("库存预热失败 template={}: {}", templateId, e.getMessage());
            return false;
        }
    }

    /** 当前 Redis 剩余库存;key 不存在或 Redis 异常返回 null */
    public Long remaining(long templateId) {
        try {
            String v = redis.opsForValue().get(stockKey(templateId));
            return v == null ? null : Long.parseLong(v);
        } catch (Exception e) {
            log.warn("读 Redis 库存失败 template={}: {}", templateId, e.getMessage());
            return null;
        }
    }

    /** 对账修正:强制回写库存值(仅在 Redis 与 DB 明显漂移时使用) */
    public boolean forceSet(long templateId, long remaining) {
        try {
            redis.opsForValue().set(stockKey(templateId), String.valueOf(remaining));
            return true;
        } catch (Exception e) {
            log.warn("对账回写库存失败 template={}: {}", templateId, e.getMessage());
            return false;
        }
    }

    static String stockKey(long templateId) {
        return "coupon:stock:" + templateId;
    }

    static String claimantsKey(long templateId) {
        return "coupon:claimants:" + templateId;
    }

    static String ucntKey(long templateId, long uid) {
        return "coupon:ucnt:" + templateId + ":" + uid;
    }
}
