package com.citywalk.coupon.messaging;

/**
 * 领券事件(v2 异步落库载体)。
 * 时间用 epochMillis 传输,消费端本地化——跨服务传时间戳不传时区语义。
 * expireAt 为活动结束时间快照,消费端生成券实例直接用,避免二次查模板。
 */
public record CouponClaimedMessage(
        long orderId,
        long uid,
        long templateId,
        long poiId,
        int amount,
        long createdAt,
        Long expireAt) {
}
