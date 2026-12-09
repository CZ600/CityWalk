package com.citywalk.coupon.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 券模板(docs/04 §2.4)。金额单位:分 */
@Data
@TableName("coupon_template")
public class CouponTemplateEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long templateId;

    private Long poiId;

    private String title;

    /** 面额(分) */
    private Integer discount;

    /** 门槛(分) */
    private Integer threshold;

    private Integer totalStock;

    /** 已发放数;库存 = totalStock - issuedStock。W2 后运行时库存以 Redis 为源,此列由异步落库回写 */
    private Integer issuedStock;

    /** 每人限领 */
    private Integer perUser;

    private LocalDateTime beginAt;

    private LocalDateTime endAt;

    /** 1 生效 2 停发 */
    private Integer status;
}
