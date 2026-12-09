package com.citywalk.coupon.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.citywalk.coupon.config.CouponProperties;
import com.citywalk.coupon.domain.CouponInstanceEntity;
import com.citywalk.coupon.domain.CouponOrderEntity;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponInstanceMapper;
import com.citywalk.coupon.mapper.CouponOrderMapper;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import com.citywalk.coupon.messaging.CouponClaimProducer;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.id.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1/v2 双路径 + 核销的纯单元测试(不依赖 MySQL/Redis/Kafka)。
 * 验证的是分流、降级、兜底与幂等语义——压测验证吞吐,单测验证正确性。
 */
@ExtendWith(MockitoExtension.class)
class CouponServiceTest {

    @Mock
    private CouponTemplateMapper templateMapper;
    @Mock
    private CouponOrderMapper orderMapper;
    @Mock
    private CouponInstanceMapper instanceMapper;
    @Mock
    private CouponPersistence persistence;
    @Mock
    private RedisCouponStock redisStock;
    @Mock
    private CouponClaimProducer producer;
    @Mock
    private ObjectProvider<CouponClaimProducer> producerProvider;

    private CouponTemplateEntity template;
    private long uid = 42L;

    @BeforeEach
    void setUp() {
        template = new CouponTemplateEntity();
        template.setTemplateId(1L);
        template.setPoiId(100L);
        template.setTitle("测试券");
        template.setDiscount(500);
        template.setTotalStock(100);
        template.setIssuedStock(0);
        template.setPerUser(1);
        template.setStatus(1);
    }

    private CouponService service(String mode) {
        CouponProperties props = new CouponProperties(mode, "coupon-claimed",
                true, true, 3000, 300000);
        return new CouponService(templateMapper, orderMapper, instanceMapper,
                persistence, redisStock, producerProvider, props);
    }

    private void givenTemplateLoaded() {
        when(templateMapper.selectById(1L)).thenReturn(template);
    }

    @Test
    @DisplayName("v2 正常路径:Redis 预扣成功 + Kafka 发送成功,请求线程不碰 DB")
    void claimV2HappyPath() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.OK);
        when(producerProvider.getIfAvailable()).thenReturn(producer);
        when(producer.send(any())).thenReturn(true);

        long orderId = service("redis").claim(uid, 1L);

        assertThat(IdGenerator.orderIdGene(orderId)).isEqualTo(uid % 10000);
        verify(producer).send(any());
        verify(persistence, never()).persistClaimed(any());
        verify(orderMapper, never()).insert(any(CouponOrderEntity.class));
    }

    @Test
    @DisplayName("v2 库存未预热:warmup 后重试一次成功")
    void claimV2NotWarmedRetries() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1))
                .thenReturn(RedisCouponStock.ClaimResult.NOT_WARMED)
                .thenReturn(RedisCouponStock.ClaimResult.OK);
        when(producerProvider.getIfAvailable()).thenReturn(producer);
        when(producer.send(any())).thenReturn(true);

        service("redis").claim(uid, 1L);

        // 预热值 = totalStock - issuedStock = 100
        verify(redisStock).warmup(1L, 100L);
        verify(producer).send(any());
    }

    @Test
    @DisplayName("v2 Kafka 发送失败:同步落库兜底,不丢单")
    void claimV2KafkaFailFallsBackToSyncPersist() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.OK);
        when(producerProvider.getIfAvailable()).thenReturn(producer);
        when(producer.send(any())).thenReturn(false);

        service("redis").claim(uid, 1L);

        verify(persistence).persistClaimed(any());
    }

    @Test
    @DisplayName("v2 售罄:业务异常,不降级不落库")
    void claimV2SoldOut() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.SOLD_OUT);

        assertThatThrownBy(() -> service("redis").claim(uid, 1L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已抢完");
        verify(persistence, never()).persistClaimed(any());
    }

    @Test
    @DisplayName("v2 超出限领:直接拒绝")
    void claimV2OverLimit() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.OVER_LIMIT);

        assertThatThrownBy(() -> service("redis").claim(uid, 1L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("限领");
    }

    @Test
    @DisplayName("v2 Redis 故障:自动降级 v1,数据库直扣交给落库层")
    void claimV2RedisDownDegradesToV1() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.FAILED);
        long orderId = IdGenerator.nextOrderId(uid);
        when(persistence.claimV1(template, uid)).thenReturn(orderId);

        assertThat(service("redis").claim(uid, 1L)).isEqualTo(orderId);

        verify(persistence).claimV1(template, uid);
        verify(producerProvider, never()).getIfAvailable();
    }

    @Test
    @DisplayName("v1 mode:完全不碰 Redis/Kafka,数据库直扣交给落库层")
    void claimV1Direct() {
        givenTemplateLoaded();
        long orderId = IdGenerator.nextOrderId(uid);
        when(persistence.claimV1(template, uid)).thenReturn(orderId);

        assertThat(service("db").claim(uid, 1L)).isEqualTo(orderId);

        verify(persistence).claimV1(template, uid);
        verify(redisStock, never()).tryClaim(anyLong(), anyLong(), eq(1));
        verify(producerProvider, never()).getIfAvailable();
    }

    @Test
    @DisplayName("v1 库存不足:落库层的已抢完原样抛给调用方")
    void claimV1SoldOut() {
        givenTemplateLoaded();
        when(persistence.claimV1(template, uid)).thenThrow(new BizException("已抢完"));

        assertThatThrownBy(() -> service("db").claim(uid, 1L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已抢完");
    }

    @Test
    @DisplayName("活动未开始:两种 mode 共用的前置校验")
    void claimBeforeBegin() {
        givenTemplateLoaded();
        template.setBeginAt(LocalDateTime.now().plusHours(1));

        assertThatThrownBy(() -> service("db").claim(uid, 1L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未开始");
    }

    @Test
    @DisplayName("核销成功:三重校验通过,CAS 更新券与订单")
    void verifyOk() {
        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(55L);
        ins.setOrderId(77L);
        ins.setPoiId(100L);
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode("abc123");
        ins.setExpireAt(LocalDateTime.now().plusDays(1));
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(ins);
        when(instanceMapper.markVerified(55L)).thenReturn(1);

        long couponId = service("db").verify(100L, "abc123");

        assertThat(couponId).isEqualTo(55L);
        verify(orderMapper).completeOrder(77L);
    }

    @Test
    @DisplayName("核销门店不符:拒绝")
    void verifyWrongPoi() {
        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(55L);
        ins.setPoiId(100L);
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode("abc123");
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(ins);

        assertThatThrownBy(() -> service("db").verify(999L, "abc123"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("门店");
    }

    @Test
    @DisplayName("重复核销:状态已非已发放,拒绝")
    void verifyAlreadyUsed() {
        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(55L);
        ins.setPoiId(100L);
        ins.setStatus(CouponInstanceEntity.STATUS_VERIFIED);
        ins.setVerifyCode("abc123");
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(ins);

        assertThatThrownBy(() -> service("db").verify(100L, "abc123"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已核销");
    }

    @Test
    @DisplayName("过期券核销:拒绝")
    void verifyExpired() {
        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(55L);
        ins.setPoiId(100L);
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode("abc123");
        ins.setExpireAt(LocalDateTime.now().minusDays(1));
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(ins);

        assertThatThrownBy(() -> service("db").verify(100L, "abc123"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("过期");
    }

    @Test
    @DisplayName("并发双花:CAS 影响行数为 0,抛核销冲突")
    void verifyCasConflict() {
        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(55L);
        ins.setOrderId(77L);
        ins.setPoiId(100L);
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode("abc123");
        ins.setExpireAt(LocalDateTime.now().plusDays(1));
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(ins);
        when(instanceMapper.markVerified(55L)).thenReturn(0);

        assertThatThrownBy(() -> service("db").verify(100L, "abc123"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("冲突");
        verify(orderMapper, never()).completeOrder(anyLong());
    }

    @Test
    @DisplayName("券码不存在")
    void verifyCodeNotFound() {
        when(instanceMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        assertThatThrownBy(() -> service("db").verify(100L, "nope"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("券码无效");
    }
}
