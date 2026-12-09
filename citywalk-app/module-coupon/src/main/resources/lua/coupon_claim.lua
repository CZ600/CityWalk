-- 券预扣 Lua 脚本(ADR-0007 v2):库存扣减 + 每人限领判断,一个脚本原子完成。
-- 面试点:两条 GET/DECR 命令分开执行的话,并发下会超发;Lua 在 Redis 内单线程执行,
-- 天然串行,这是「把竞态压到单点」的标准做法。
--
-- KEYS[1] 库存    coupon:stock:{templateId}
-- KEYS[2] 领取名单 coupon:claimants:{templateId}(SET,供对账任务核对)
-- KEYS[3] 用户计数 coupon:ucnt:{templateId}:{uid}
-- ARGV[1] per_user 每人限领
-- ARGV[2] uid
--
-- 返回值:>=0 成功(返回扣减后剩余库存);-1 售罄;-2 超出限领;-3 库存未预热
local stock = redis.call('GET', KEYS[1])
if not stock then
    return -3
end

-- 先记用户领取数:失败路径要回滚,保证脚本无副作用残留
local cnt = redis.call('INCR', KEYS[3])
if cnt == 1 then
    redis.call('EXPIRE', KEYS[3], 604800) -- 7 天,长于任何活动周期
end
if cnt > tonumber(ARGV[1]) then
    redis.call('DECR', KEYS[3])
    return -2
end

if tonumber(stock) <= 0 then
    redis.call('DECR', KEYS[3])
    return -1
end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[2])
return tonumber(stock) - 1
