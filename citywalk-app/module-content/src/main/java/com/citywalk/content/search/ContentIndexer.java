package com.citywalk.content.search;

import com.citywalk.content.domain.ContentEntity;

/**
 * 内容搜索索引写入——ES 接入的「替换缝」:
 * 默认 Noop(不装 ES 也能跑),profile=full 时切 Es 实现,业务代码零改动。
 */
public interface ContentIndexer {

    /** 新增/更新索引(幂等:同 contentId 重复调用结果是覆盖) */
    void upsert(ContentEntity content);

    /** 下线/删除时移出索引 */
    void remove(long contentId);
}
