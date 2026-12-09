package com.citywalk.coupon.reconcile;

import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.coupon.service.RedisCouponStock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 对账三态测试:一致 / DB 落后 / Redis 异常。
 * 对账是异步链路的一致性兜底——它自己的分支必须先被单测覆盖。
 */
@ExtendWith(MockitoExtension.class)
class CouponReconcileTaskTest {

    @Mock
    private CouponTemplateMapper templateMapper;
    @Mock
    private RedisCouponStock redisStock;

    private CouponReconcileTask task;

    @BeforeEach
    void setUp() {
        task = new CouponReconcileTask(templateMapper, redisStock);
    }

    private CouponTemplateEntity template(long id, int total, int issued) {
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setTemplateId(id);
        t.setTotalStock(total);
        t.setIssuedStock(issued);
        t.setStatus(1);
        return t;
    }

    @Test
    @DisplayName("一致:双方剩余相等,不动任何数据")
    void consistentNoop() {
        when(templateMapper.selectList(any())).thenReturn(List.of(template(1L, 100, 10)));
        when(redisStock.remaining(1L)).thenReturn(90L);

        task.reconcile();

        verify(templateMapper, never()).alignIssued(anyLong(), anyLong());
        verify(redisStock, never()).forceSet(anyLong(), anyLong());
    }

    @Test
    @DisplayName("DB 落后(Kafka 滞后):以 Redis 为准回补 DB 的 issued_stock")
    void dbBehindCatchUp() {
        // Redis 已扣 10 笔(remaining 90),DB 只记到 0 笔(remaining 100)
        when(templateMapper.selectList(any())).thenReturn(List.of(template(1L, 100, 0)));
        when(redisStock.remaining(1L)).thenReturn(90L);

        task.reconcile();

        verify(templateMapper).alignIssued(1L, 10L);
    }

    @Test
    @DisplayName("Redis 高于 DB(被误重置/v1 降级直写):以 DB 为准修 Redis")
    void redisAheadRepairedToDb() {
        // DB 已发 20(remaining 80),Redis 显示 85 —— 多出来的 5 是脏数据
        when(templateMapper.selectList(any())).thenReturn(List.of(template(2L, 100, 20)));
        when(redisStock.remaining(2L)).thenReturn(85L);

        task.reconcile();

        verify(redisStock).forceSet(2L, 80L);
    }

    @Test
    @DisplayName("key 缺失:用 DB 剩余预热,不做修正")
    void missingKeyWarmupOnly() {
        when(templateMapper.selectList(any())).thenReturn(List.of(template(3L, 100, 30)));
        when(redisStock.remaining(3L)).thenReturn(null);

        task.reconcile();

        verify(redisStock).warmup(3L, 70L);
        verify(templateMapper, never()).alignIssued(anyLong(), anyLong());
    }
}
