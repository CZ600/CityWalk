package com.citywalk.coupon.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.citywalk.coupon.domain.CouponOrderEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface CouponOrderMapper extends BaseMapper<CouponOrderEntity> {

    /** 核销完成后订单闭环:已创建→已完成(幂等,重复调用影响 0 行) */
    @Update("""
            UPDATE coupon_order
            SET status = 2
            WHERE order_id = #{orderId}
              AND status = 1
            """)
    int completeOrder(@Param("orderId") long orderId);
}
