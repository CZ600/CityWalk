package com.citywalk.coupon.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface CouponTemplateMapper extends BaseMapper<CouponTemplateEntity> {

    /**
     * v1 扣减:数据库直扣。
     * TODO(W2):用它压测出热点行锁问题(QPS 掉到几百、锁等待飙升),
     * 然后演进到 Redis Lua 预扣(ADR-0007)——v1 存在的意义就是当反面教材,留好压测数据。
     */
    @Update("""
            UPDATE coupon_template
            SET issued_stock = issued_stock + 1
            WHERE template_id = #{templateId}
              AND issued_stock < total_stock
              AND status = 1
            """)
    int issueOne(@Param("templateId") long templateId);

    /**
     * 对账回写:把 issued_stock 对齐到对账计算出的值(仅由 CouponReconcileTask 调用)。
     * 与 issueOne 的 +1 语义不同,这里直接 SET 绝对值,调用方保证方向正确(只增不减)。
     */
    @Update("""
            UPDATE coupon_template
            SET issued_stock = #{issued}
            WHERE template_id = #{templateId}
            """)
    int alignIssued(@Param("templateId") long templateId, @Param("issued") long issued);
}
