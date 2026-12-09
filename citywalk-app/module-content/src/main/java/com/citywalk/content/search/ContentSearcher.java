package com.citywalk.content.search;

import com.citywalk.content.domain.ContentEntity;

import java.util.List;

/**
 * 内容搜索读路径:ES(主,profile=full)/ DB LIKE(兜底)。
 * 接口先行,调用方(Controller)只依赖它——搜索基础设施可替换。
 */
public interface ContentSearcher {

    List<ContentEntity> search(String keyword, int limit);
}
