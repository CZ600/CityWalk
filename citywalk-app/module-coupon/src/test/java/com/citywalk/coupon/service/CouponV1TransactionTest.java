package com.citywalk.coupon.service;

import com.citywalk.coupon.config.CouponProperties;
import com.citywalk.coupon.domain.CouponInstanceEntity;
import com.citywalk.coupon.domain.CouponOrderEntity;
import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.mapper.CouponInstanceMapper;
import com.citywalk.coupon.mapper.CouponOrderMapper;
import com.citywalk.coupon.mapper.CouponTemplateMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1 事务边界回归测试。
 *
 * @Transactional 靠 Spring 代理在方法前后开/提交事务;同类自调用走的是原始对象,代理被绕过,
 * 注解不生效——v1 的写入曾放在 CouponService 里、被 claim() 内部调用,正是这种情况。
 * 这里起一个最小的 Spring 容器(只开事务管理,mapper 全部 mock),从领券入口 claim() 打进去,
 * 断言三次写入落在「开事务」与「提交」之间,写入失败时走「回滚」。
 * 普通单测里对象是 new 出来的、没有代理,覆盖不到这一点。
 *
 * 事务管理器也是 mock:断言的是开/提交/回滚的调用与先后次序,真正的撤销由数据库完成。
 */
class CouponV1TransactionTest {

    private static final long UID = 42L;
    private static final long TEMPLATE_ID = 1L;

    private AnnotationConfigApplicationContext ctx;
    private PlatformTransactionManager txManager;
    private CouponTemplateMapper templateMapper;
    private CouponOrderMapper orderMapper;
    private CouponInstanceMapper instanceMapper;
    private RedisCouponStock redisStock;
    private CouponService couponService;

    @AfterEach
    void closeContext() {
        ctx.close();
    }

    @Test
    @DisplayName("db 模式:从 claim() 进去,v1 的三次写入包在同一个事务里")
    void v1WritesRunInsideOneTransaction() {
        startContext("db");

        couponService.claim(UID, TEMPLATE_ID);

        InOrder inOrder = inOrder(txManager, templateMapper, orderMapper, instanceMapper);
        inOrder.verify(txManager).getTransaction(any());
        inOrder.verify(templateMapper).issueOne(TEMPLATE_ID);
        inOrder.verify(orderMapper).insert(any(CouponOrderEntity.class));
        inOrder.verify(instanceMapper).insert(any(CouponInstanceEntity.class));
        inOrder.verify(txManager).commit(any());
        verify(txManager, times(1)).getTransaction(any());
        verify(txManager, never()).rollback(any());
    }

    @Test
    @DisplayName("db 模式:券实例写入失败,事务走回滚而不是提交")
    void v1RollsBackWhenLaterWriteFails() {
        startContext("db");
        when(instanceMapper.insert(any(CouponInstanceEntity.class)))
                .thenThrow(new DuplicateKeyException("模拟券实例写入失败"));

        assertThatThrownBy(() -> couponService.claim(UID, TEMPLATE_ID))
                .isInstanceOf(DuplicateKeyException.class);

        InOrder inOrder = inOrder(txManager, templateMapper, orderMapper, instanceMapper);
        inOrder.verify(txManager).getTransaction(any());
        inOrder.verify(templateMapper).issueOne(TEMPLATE_ID);
        inOrder.verify(orderMapper).insert(any(CouponOrderEntity.class));
        inOrder.verify(instanceMapper).insert(any(CouponInstanceEntity.class));
        inOrder.verify(txManager).rollback(any());
        verify(txManager, never()).commit(any());
    }

    @Test
    @DisplayName("redis 模式下 Redis 不可用:降级到 v1 的写入同样包在事务里")
    void degradedV1RunsInsideTransaction() {
        startContext("redis");
        when(redisStock.tryClaim(TEMPLATE_ID, UID, 1)).thenReturn(RedisCouponStock.ClaimResult.FAILED);

        couponService.claim(UID, TEMPLATE_ID);

        verify(redisStock).tryClaim(TEMPLATE_ID, UID, 1);
        verify(templateMapper).issueOne(TEMPLATE_ID);
        verify(orderMapper).insert(any(CouponOrderEntity.class));
        verify(instanceMapper).insert(any(CouponInstanceEntity.class));
        verify(txManager).commit(any());
        verify(txManager, never()).rollback(any());
    }

    /** 按线上方式装配:构造器注入 + CGLIB 代理,唯一替换掉的是数据源和中间件 */
    private void startContext(String mode) {
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        templateMapper = mock(CouponTemplateMapper.class);
        orderMapper = mock(CouponOrderMapper.class);
        instanceMapper = mock(CouponInstanceMapper.class);
        redisStock = mock(RedisCouponStock.class);
        when(templateMapper.selectById(TEMPLATE_ID)).thenReturn(activeTemplate());
        when(templateMapper.issueOne(TEMPLATE_ID)).thenReturn(1);

        ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean(PlatformTransactionManager.class, () -> txManager);
        ctx.registerBean(CouponTemplateMapper.class, () -> templateMapper);
        ctx.registerBean(CouponOrderMapper.class, () -> orderMapper);
        ctx.registerBean(CouponInstanceMapper.class, () -> instanceMapper);
        ctx.registerBean(RedisCouponStock.class, () -> redisStock);
        ctx.registerBean(CouponProperties.class, () -> new CouponProperties(mode, "coupon-claimed",
                true, true, 3000, 300000));
        ctx.registerBean(CouponPersistence.class);
        ctx.registerBean(CouponService.class);
        ctx.register(TxConfig.class);
        ctx.refresh();

        couponService = ctx.getBean(CouponService.class);
        // 前提:两个 Bean 确实被事务代理包住了,否则下面的断言红得没有意义
        assertThat(AopUtils.isAopProxy(couponService)).isTrue();
        assertThat(AopUtils.isAopProxy(ctx.getBean(CouponPersistence.class))).isTrue();
    }

    private static CouponTemplateEntity activeTemplate() {
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setTemplateId(TEMPLATE_ID);
        t.setPoiId(100L);
        t.setDiscount(500);
        t.setTotalStock(100);
        t.setIssuedStock(0);
        t.setPerUser(1);
        t.setStatus(1);
        t.setBeginAt(LocalDateTime.now().minusMinutes(1));
        t.setEndAt(LocalDateTime.now().plusDays(7));
        return t;
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TxConfig {
    }
}
