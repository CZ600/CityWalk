package com.citywalk.content.messaging;

import com.citywalk.content.domain.ContentEntity;
import com.citywalk.content.search.ContentIndexer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 内容事件消费:outbox 投递器发来的 content.published/online/offline → 同步 ES。
 *
 * 幂等来源:索引侧 PUT /content/_doc/{id} 是覆盖写;乱序(offline 先到后 online
 * 后到)在单分区内不会发生——事件键是 contentId,同 key 进同分区,有序。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "citywalk.content.kafka-enabled", havingValue = "true", matchIfMissing = true)
public class ContentEventConsumer {

    private final ContentIndexer indexer;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${citywalk.content.topic:content-events}", groupId = "content-es-sync")
    public void onEvent(String payload) {
        try {
            JsonNode node = objectMapper.readTree(payload);
            String event = node.path("event").asText("");
            long contentId = node.path("contentId").asLong();
            switch (event) {
                case "content.published", "content.online" -> indexer.upsert(toEntity(node));
                case "content.offline" -> indexer.remove(contentId);
                default -> log.warn("未知内容事件,跳过: {}", event);
            }
        } catch (Exception e) {
            log.error("内容事件处理失败(毒丸保护,跳过): {}", payload, e);
        }
    }

    private ContentEntity toEntity(JsonNode node) throws com.fasterxml.jackson.core.JsonProcessingException {
        return objectMapper.treeToValue(node, ContentEntity.class);
    }
}
