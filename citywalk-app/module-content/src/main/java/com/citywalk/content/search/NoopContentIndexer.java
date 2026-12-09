package com.citywalk.content.search;

import com.citywalk.content.domain.ContentEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

/**
 * 空实现(默认):没有 ES 的部署形态下,同步事件只记日志。
 * 搜索请求由 DbContentSearcher 的 LIKE 兜底——功能不缺,只是排序与相关性差。
 */
@Slf4j
@Component
@ConditionalOnMissingBean(ContentIndexer.class)
public class NoopContentIndexer implements ContentIndexer {

    @Override
    public void upsert(ContentEntity content) {
        log.debug("ES 未启用(profile=full 才接),跳过索引 contentId={}", content.getContentId());
    }

    @Override
    public void remove(long contentId) {
        log.debug("ES 未启用,跳过删除索引 contentId={}", contentId);
    }
}
