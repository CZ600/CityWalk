package com.citywalk.coupon.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 券实例。核销状态机:1 已发放 → 2 已使用 / 3 已过期 / 4 已退款。
 * 核销用 CAS(UPDATE ... WHERE status=1),幂等键 = 券码 + 商户 + 时间窗(docs/03 §2.5)。
 */
@Data
@TableName("coupon_instance")
public class CouponInstanceEntity {

    public static final int STATUS_ISSUED = 1;
    public static final int STATUS_VERIFIED = 2;

    @TableId(type = IdType.ASSIGN_ID)
    private Long couponId;

    private Long orderId;

    private Long templateId;

    private Long uid;

    private Long poiId;

    private Integer status;

    /** 核销码,全局唯一 */
    private String verifyCode;

    private LocalDateTime expireAt;

    private LocalDateTime verifiedAt;
}
