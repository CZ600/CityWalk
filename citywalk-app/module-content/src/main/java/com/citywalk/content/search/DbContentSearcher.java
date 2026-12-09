package com.citywalk.content.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.citywalk.content.domain.ContentEntity;
import com.citywalk.content.domain.ContentStatus;
import com.citywalk.content.mapper.ContentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * DB LIKE 兜底搜索(默认装配,无 ES 环境)。
 * 前缀无法走索引必然全表扫——所以只查 ONLINE 内容并强 LIMIT,
 * 明确接受「相关性差」换取零依赖;量级上来切 profile=full 即换 ES,接口不变。
 */
@Slf4j
@Service
@Profile("!full")
@RequiredArgsConstructor
public class DbContentSearcher implements ContentSearcher {

    private final ContentMapper contentMapper;

    @Override
    public List<ContentEntity> search(String keyword, int limit) {
        return contentMapper.selectList(new LambdaQueryWrapper<ContentEntity>()
                .eq(ContentEntity::getAuditStatus, ContentStatus.ONLINE.getCode())
                .and(w -> w.like(ContentEntity::getTitle, keyword)
                        .or()
                        .like(ContentEntity::getBody, keyword))
                .orderByDesc(ContentEntity::getContentId)
                .last("LIMIT " + Math.min(limit, 50)));
    }
}
