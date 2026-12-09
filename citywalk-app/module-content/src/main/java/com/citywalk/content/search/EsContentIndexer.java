package com.citywalk.content.search;

import com.citywalk.content.domain.ContentEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ES 索引实现(--spring.profiles.active=full 才装配,docker-compose 的 es 服务)。
 *
 * 用 RestClient 直连而不是 spring-data-elasticsearch:
 * 本项目对 ES 只有「按 id 写 + multi_match 查」两个动作,引一整套 repository
 * 抽象不值——依赖面越小,面试时越讲得清每一层在干什么。
 *
 * 幂等:PUT /content/_doc/{id} 同 id 重复写是覆盖语义,天然配合 at-least-once 消费。
 */
@Slf4j
@Component
@Profile("full")
public class EsContentIndexer implements ContentIndexer {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public EsContentIndexer(@Value("${citywalk.es.base-url:http://localhost:9200}") String baseUrl,
                            ObjectMapper objectMapper) {
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
        this.objectMapper = objectMapper;
    }

    @Override
    public void upsert(ContentEntity content) {
        try {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("contentId", content.getContentId());
            doc.put("authorId", content.getAuthorId());
            doc.put("type", content.getType());
            doc.put("title", content.getTitle());
            doc.put("body", content.getBody());
            // poiIds 在 MySQL 是 JSON 字符串 "[1,2]",索引里存数组便于 terms 查询
            doc.put("poiIds", content.getPoiIds() == null || content.getPoiIds().isBlank()
                    ? java.util.List.of()
                    : objectMapper.readValue(content.getPoiIds(), java.util.List.class));
            doc.put("lng", content.getLng());
            doc.put("lat", content.getLat());
            doc.put("auditStatus", content.getAuditStatus());

            restClient.put()
                    .uri("/content/_doc/{id}", content.getContentId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(doc))
                    .retrieve()
                    .toBodilessEntity();
            log.debug("ES 索引完成 contentId={}", content.getContentId());
        } catch (Exception e) {
            // 索引失败不抛:搜索是旁路能力,不能阻塞消费;靠下一轮内容变更重写自愈
            log.warn("ES 索引失败 contentId={}: {}", content.getContentId(), e.getMessage());
        }
    }

    @Override
    public void remove(long contentId) {
        try {
            restClient.delete()
                    .uri("/content/_doc/{id}", contentId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("ES 删除失败 contentId={}: {}", contentId, e.getMessage());
        }
    }
}
