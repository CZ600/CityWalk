package com.citywalk.content.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.citywalk.content.domain.ContentEntity;
import com.citywalk.content.domain.ContentStatus;
import com.citywalk.content.domain.OutboxEntity;
import com.citywalk.content.mapper.ContentMapper;
import com.citywalk.content.mapper.OutboxMapper;
import com.citywalk.platform.common.exception.BizException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Outbox 写侧语义:哪些状态迁移产生事件、payload 带什么、事务边界内写入。
 * (ADR-0006:事件与业务数据同事务,这里验证「同方法内 insert 顺序与内容」。)
 */
@ExtendWith(MockitoExtension.class)
class ContentServiceOutboxTest {

    @Mock
    private ContentMapper contentMapper;
    @Mock
    private OutboxMapper outboxMapper;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private ContentService service;

    @BeforeEach
    void setUp() {
        // 纯单测没有 MyBatis 启动流程,手动注册实体元数据供 LambdaUpdateWrapper 解析列名
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ContentEntity.class);
        service = new ContentService(contentMapper, outboxMapper, objectMapper);
        ReflectionTestUtils.setField(service, "topic", "content-events");
    }

    private ContentEntity content(long id, int status) {
        ContentEntity c = new ContentEntity();
        c.setContentId(id);
        c.setAuthorId(9L);
        c.setType(1);
        c.setTitle("武康路咖啡攻略");
        c.setBody("安福路到武康路,三家小店...");
        c.setPoiIds("[101,102]");
        c.setAuditStatus(status);
        return c;
    }

    @Test
    @DisplayName("发布:同事务写 outbox(content.published),payload 含检索所需字段")
    void publishWritesOutbox() {
        when(contentMapper.insert(any(ContentEntity.class))).thenReturn(1);

        service.publish(content(11L, ContentStatus.DRAFT.getCode()));

        ArgumentCaptor<OutboxEntity> captor = ArgumentCaptor.forClass(OutboxEntity.class);
        verify(outboxMapper).insert(captor.capture());
        OutboxEntity outbox = captor.getValue();
        assertThat(outbox.getTopic()).isEqualTo("content-events");
        assertThat(outbox.getEventKey()).isEqualTo("11");
        assertThat(outbox.getStatus()).isEqualTo(OutboxEntity.STATUS_PENDING);
        assertThat(outbox.getPayload())
                .contains("content.published")
                .contains("武康路咖啡攻略");
    }

    @Test
    @DisplayName("审核通过上线:AUDITING → ONLINE 产生 content.online 事件")
    void transitionOnlineWritesOutbox() {
        when(contentMapper.selectById(11L)).thenReturn(content(11L, ContentStatus.AUDITING.getCode()));
        when(contentMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.transition(11L, ContentStatus.ONLINE);

        ArgumentCaptor<OutboxEntity> captor = ArgumentCaptor.forClass(OutboxEntity.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("content.online");
    }

    @Test
    @DisplayName("下线:ONLINE → OFFLINE 产生 content.offline 事件")
    void transitionOfflineWritesOutbox() {
        when(contentMapper.selectById(11L)).thenReturn(content(11L, ContentStatus.ONLINE.getCode()));
        when(contentMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.transition(11L, ContentStatus.OFFLINE);

        ArgumentCaptor<OutboxEntity> captor = ArgumentCaptor.forClass(OutboxEntity.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("content.offline");
    }

    @Test
    @DisplayName("驳回等迁移:不产生事件(搜索可见性未变化)")
    void transitionRejectNoOutbox() {
        when(contentMapper.selectById(11L)).thenReturn(content(11L, ContentStatus.AUDITING.getCode()));
        when(contentMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        service.transition(11L, ContentStatus.REJECTED);

        verify(outboxMapper, never()).insert(any(OutboxEntity.class));
    }

    @Test
    @DisplayName("CAS 竞争失败:抛业务异常,不写 outbox(事件只跟成功的状态变更走)")
    void transitionCasFailNoOutbox() {
        when(contentMapper.selectById(11L)).thenReturn(content(11L, ContentStatus.AUDITING.getCode()));
        when(contentMapper.update(any(), any(Wrapper.class))).thenReturn(0);

        assertThatThrownBy(() -> service.transition(11L, ContentStatus.ONLINE))
                .isInstanceOf(BizException.class);
        verify(outboxMapper, never()).insert(any(OutboxEntity.class));
    }
}
