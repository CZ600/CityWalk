package com.citywalk.feed.rank;

import java.util.List;

/**
 * 排序服务——本模块最重要的「替换缝」。
 *
 * v1:RuleRankService(距离衰减 × 评分,零依赖,冷启动可用)
 * v2(W6+,按 ADR-003 复审条件触发):LightGBM 精排,特征进特征空间,
 *     距离按衰减函数参与打分:score = base_score * exp(-distance / radius_factor)。
 * 换实现只动 Spring Bean,调用方(feed)零改动——这就是「为推荐升级预留的缝」。
 */
public interface RankService {

    List<RankedItem> rank(List<Candidate> candidates);

    /** 候选:POI + 与用户的直线距离(米) */
    record Candidate(long poiId, String name, String category,
                     double rating, Integer priceAvg,
                     double distanceMeters, double lng, double lat) {
    }

    /** 结果:候选 + 最终分数(降序) */
    record RankedItem(Candidate candidate, double score) {
    }
}
