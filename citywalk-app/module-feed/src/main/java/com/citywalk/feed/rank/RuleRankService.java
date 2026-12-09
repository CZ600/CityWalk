package com.citywalk.feed.rank;

import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

/**
 * 规则排序(v1):score = rating² × exp(-distance / radiusFactor)。
 *
 * 设计依据(docs/01 §6):用户愿意为好店多走一段路——距离不硬过滤,按衰减函数参与打分。
 * rating² 放大优质供给的权重;radiusFactor=2000m 表示 2km 处分数衰减到 ~37%。
 * TODO(W6+):样本量到位后换 LightGBM 实现(ADR-003),本实现保留为降级路径。
 */
@Service
public class RuleRankService implements RankService {

    private static final double RADIUS_FACTOR_M = 2000.0;

    @Override
    public List<RankedItem> rank(List<Candidate> candidates) {
        return candidates.stream()
                .map(c -> new RankedItem(c, score(c)))
                .sorted(Comparator.comparingDouble(RankedItem::score).reversed())
                .toList();
    }

    double score(Candidate c) {
        double base = c.rating() * c.rating();
        return base * Math.exp(-c.distanceMeters() / RADIUS_FACTOR_M);
    }
}
