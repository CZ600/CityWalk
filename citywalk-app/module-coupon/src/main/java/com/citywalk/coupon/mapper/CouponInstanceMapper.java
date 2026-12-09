package com.citywalk.coupon.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.citywalk.coupon.domain.CouponInstanceEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface CouponInstanceMapper extends BaseMapper<CouponInstanceEntity> {

    /**
     * 核销 CAS:只允许 已发放→已使用 一次跃迁。
     * 并发双花时,同一券的两个核销请求只有一个影响行数为 1(docs/03 §2.5)。
     */
    @Update("""
            UPDATE coupon_instance
            SET status = 2, verified_at = NOW(3)
            WHERE coupon_id = #{couponId}
              AND status = 1
            """)
    int markVerified(@Param("couponId") long couponId);
}
