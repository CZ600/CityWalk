package com.citywalk.coupon.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 领券订单。order_id 由 IdGenerator.nextOrderId(uid) 生成——uid 基因埋入高位,
 * 为未来分库分表预留路由键(8 库 × 32 表时同 uid 同库,docs/04 §3.1)。
 */
@Data
@TableName("coupon_order")
public class CouponOrderEntity {

    @TableId
    private Long orderId;

    private Long uid;

    private Long templateId;

    private Long poiId;

    /** 券面额(分),快照,防模板改价 */
    private Integer amount;

    /** 1 已创建 2 已完成 3 已回滚 */
    private Integer status;

    private LocalDateTime createdAt;
}
