package com.citywalk.content.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.citywalk.content.domain.ContentEntity;
import com.citywalk.content.domain.ContentStateMachine;
import com.citywalk.content.domain.ContentStatus;
import com.citywalk.content.domain.OutboxEntity;
import com.citywalk.content.mapper.ContentMapper;
import com.citywalk.content.mapper.OutboxMapper;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.platform.common.id.IdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ContentService {

    private final ContentMapper contentMapper;
    private final OutboxMapper outboxMapper;
    private final ObjectMapper objectMapper;

    @Value("${citywalk.content.topic:content-events}")
    private String topic;

    /**
     * 发布:草稿落 PENDING(待审) + 同事务写 outbox(content.published)。
     * 事务保证「内容与事件要么都可见、要么都没有」,投递器只管搬运(ADR-0006)。
     */
    @Transactional
    public long publish(ContentEntity content) {
        content.setAuditStatus(ContentStatus.PENDING.getCode());
        contentMapper.insert(content);
        writeOutbox(content, "content.published");
        return content.getContentId();
    }

    /**
     * 状态迁移:CAS 更新,并发下仅一次生效(docs/03 §2.3)。
     * 上线/下线这类影响搜索可见性的事件再补一条 outbox,由消费端同步 ES。
     */
    @Transactional
    public void transition(long contentId, ContentStatus target) {
        ContentEntity content = contentMapper.selectById(contentId);
        if (content == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "内容不存在");
        }
        int expect = content.getAuditStatus();
        ContentStateMachine.transition(content, target);
        int updated = contentMapper.update(null, new LambdaUpdateWrapper<ContentEntity>()
                .eq(ContentEntity::getContentId, contentId)
                .eq(ContentEntity::getAuditStatus, expect)
                .set(ContentEntity::getAuditStatus, target.getCode()));
        if (updated == 0) {
            throw new BizException("状态已变更,请刷新后重试(CAS 竞争)");
        }
        if (target == ContentStatus.ONLINE) {
            writeOutbox(content, "content.online");
        } else if (target == ContentStatus.OFFLINE) {
            writeOutbox(content, "content.offline");
        }
    }

    public ContentEntity get(long contentId) {
        ContentEntity content = contentMapper.selectById(contentId);
        if (content == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "内容不存在");
        }
        return content;
    }

    /** 业务事务内写 outbox:事件与业务数据同生共死(ADR-0006 的前半段) */
    private void writeOutbox(ContentEntity content, String event) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("event", event);
            payload.put("contentId", content.getContentId());
            payload.put("authorId", content.getAuthorId());
            payload.put("type", content.getType());
            payload.put("title", content.getTitle());
            payload.put("body", content.getBody());
            payload.put("poiIds", content.getPoiIds());
            payload.put("lng", content.getLng());
            payload.put("lat", content.getLat());
            payload.put("auditStatus", content.getAuditStatus());

            OutboxEntity outbox = new OutboxEntity();
            outbox.setEventId(IdGenerator.nextId());
            outbox.setTopic(topic);
            outbox.setEventKey(String.valueOf(content.getContentId()));
            outbox.setPayload(objectMapper.writeValueAsString(payload));
            outbox.setStatus(OutboxEntity.STATUS_PENDING);
            outbox.setRetryCount(0);
            outbox.setCreatedAt(LocalDateTime.now());
            outboxMapper.insert(outbox);
        } catch (Exception e) {
            // outbox 写失败让整个事务回滚:宁可内容发不出去,不能出现「无事件的上线内容」
            throw new IllegalStateException("outbox 写入失败: " + e.getMessage(), e);
        }
    }
}
