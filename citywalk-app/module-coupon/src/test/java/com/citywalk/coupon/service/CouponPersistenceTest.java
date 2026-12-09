package com.citywalk.coupon.service;

import com.citywalk.coupon.domain.CouponInstanceEntity;
import com.citywalk.coupon.domain.CouponOrderEntity;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponInstanceMapper;
import com.citywalk.coupon.mapper.CouponOrderMapper;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.id.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 落库层的纯单元测试:v1 直扣的三写与守卫、v2 落库的组装。
 * 事务边界是否生效不在这里验证(new 出来的对象没有代理),见 CouponV1TransactionTest。
 */
@ExtendWith(MockitoExtension.class)
class CouponPersistenceTest {

    private static final long UID = 42L;
    private static final long TEMPLATE_ID = 1L;
    /** expire_at 列是 DATETIME(3):快照按毫秒精度往返,不丢信息 */
    private static final LocalDateTime TEMPLATE_END = LocalDateTime.of(2026, 12, 31, 23, 59, 59, 123_000_000);

    @Mock
    private CouponTemplateMapper templateMapper;
    @Mock
    private CouponOrderMapper orderMapper;
    @Mock
    private CouponInstanceMapper instanceMapper;

    private CouponPersistence persistence;

    @BeforeEach
    void setUp() {
        persistence = new CouponPersistence(orderMapper, instanceMapper, templateMapper);
    }

    @Test
    @DisplayName("v1 直扣:守卫式扣库存 → 插订单 → 插券实例,返回订单号")
    void claimV1WritesInOrder() {
        when(templateMapper.issueOne(TEMPLATE_ID)).thenReturn(1);

        long orderId = persistence.claimV1(template(), UID);

        ArgumentCaptor<CouponOrderEntity> orderCaptor = ArgumentCaptor.forClass(CouponOrderEntity.class);
        ArgumentCaptor<CouponInstanceEntity> insCaptor = ArgumentCaptor.forClass(CouponInstanceEntity.class);
        InOrder inOrder = inOrder(templateMapper, orderMapper, instanceMapper);
        inOrder.verify(templateMapper).issueOne(TEMPLATE_ID);
        inOrder.verify(orderMapper).insert(orderCaptor.capture());
        inOrder.verify(instanceMapper).insert(insCaptor.capture());

        CouponOrderEntity order = orderCaptor.getValue();
        assertThat(order.getOrderId()).isEqualTo(orderId);
        assertThat(order.getUid()).isEqualTo(UID);
        assertThat(order.getTemplateId()).isEqualTo(TEMPLATE_ID);
        assertThat(order.getPoiId()).isEqualTo(100L);
        assertThat(order.getAmount()).isEqualTo(500);
        assertThat(order.getStatus()).isEqualTo(1);

        CouponInstanceEntity ins = insCaptor.getValue();
        assertThat(ins.getOrderId()).isEqualTo(orderId);
        assertThat(ins.getUid()).isEqualTo(UID);
        assertThat(ins.getTemplateId()).isEqualTo(TEMPLATE_ID);
        assertThat(ins.getPoiId()).isEqualTo(100L);
        assertThat(ins.getStatus()).isEqualTo(CouponInstanceEntity.STATUS_ISSUED);
        assertThat(ins.getVerifyCode()).hasSize(16);
        assertThat(ins.getExpireAt()).isEqualTo(TEMPLATE_END);
        assertThat(IdGenerator.orderIdGene(orderId)).isEqualTo(UID);
    }

    @Test
    @DisplayName("v1 库存不足:守卫式 UPDATE 影响行数为 0,抛已抢完,不写订单和券")
    void claimV1SoldOutWritesNothing() {
        when(templateMapper.issueOne(TEMPLATE_ID)).thenReturn(0);

        assertThatThrownBy(() -> persistence.claimV1(template(), UID))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已抢完");

        verify(orderMapper, never()).insert(any(CouponOrderEntity.class));
        verify(instanceMapper, never()).insert(any(CouponInstanceEntity.class));
    }

    @Test
    @DisplayName("v2 落库:订单 + 券实例 + 模板库存回写,与 v1 共用同一份组装")
    void persistClaimedWritesOrderInstanceAndStock() {
        persistence.persistClaimed(CouponService.toMessage(template(), UID, 100L));

        ArgumentCaptor<CouponOrderEntity> orderCaptor = ArgumentCaptor.forClass(CouponOrderEntity.class);
        ArgumentCaptor<CouponInstanceEntity> insCaptor = ArgumentCaptor.forClass(CouponInstanceEntity.class);
        InOrder inOrder = inOrder(orderMapper, instanceMapper, templateMapper);
        inOrder.verify(orderMapper).insert(orderCaptor.capture());
        inOrder.verify(instanceMapper).insert(insCaptor.capture());
        inOrder.verify(templateMapper).issueOne(TEMPLATE_ID);

        assertThat(orderCaptor.getValue().getOrderId()).isEqualTo(100L);
        assertThat(orderCaptor.getValue().getAmount()).isEqualTo(500);
        CouponInstanceEntity ins = insCaptor.getValue();
        assertThat(ins.getOrderId()).isEqualTo(100L);
        assertThat(ins.getUid()).isEqualTo(UID);
        assertThat(ins.getExpireAt()).isEqualTo(TEMPLATE_END);
    }

    private static CouponTemplateEntity template() {
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setTemplateId(TEMPLATE_ID);
        t.setPoiId(100L);
        t.setDiscount(500);
        t.setTotalStock(100);
        t.setIssuedStock(0);
        t.setPerUser(1);
        t.setStatus(1);
        t.setEndAt(TEMPLATE_END);
        return t;
    }
}
