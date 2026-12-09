package com.citywalk.feed.service;

import com.citywalk.feed.cache.NearbyResultCache;
import com.citywalk.feed.rank.RankService;
import com.citywalk.platform.common.util.GeoUtil;
import com.citywalk.poi.domain.PoiEntity;
import com.citywalk.poi.service.PoiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 附近召回(ADR-0002 单机简化版):
 *   缓存(W3):网格化结果缓存,TTL 抖动 + SETNX 单飞 + 空结果负缓存
 *   主路径:Redis GEO(GEORADIUS)取候选 → 批量查详情 → 规则排序
 *   兜底路径:Redis 异常/为空 → DB 包围盒检索(docs/06 §3 降级链)
 * 召回与排序分离:召回解决「有哪些」,排序解决「先看谁」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NearbyService {

    private static final int CANDIDATE_LIMIT = 200;

    private final StringRedisTemplate redis;
    private final PoiService poiService;
    private final RankService rankService;
    private final NearbyResultCache resultCache;

    public List<RankService.RankedItem> nearby(double lng, double lat, double radiusKm, int limit) {
        String key = NearbyResultCache.buildKey(lng, lat, radiusKm, limit);
        return resultCache.getOrLoad(key, () -> compute(lng, lat, radiusKm, limit));
    }

    /** 缓存未命中时的完整计算:GEO 召回 → 详情 → 排序 */
    private List<RankService.RankedItem> compute(double lng, double lat, double radiusKm, int limit) {
        List<RankService.Candidate> candidates = recallFromRedis(lng, lat, radiusKm);
        if (candidates.isEmpty()) {
            log.debug("Redis GEO 无候选,走 DB 兜底 lng={} lat={}", lng, lat);
            candidates = recallFromDb(lng, lat, radiusKm);
        }
        return rankService.rank(candidates).stream()
                .limit(limit)
                .toList();
    }

    /** 主路径:Redis GEO。member=poiId,一次 GEORADIUS 拿 id+距离 */
    private List<RankService.Candidate> recallFromRedis(double lng, double lat, double radiusKm) {
        try {
            Circle circle = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
            RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                    .newGeoRadiusArgs()
                    .includeDistance()
                    .sortAscending()
                    .limit(CANDIDATE_LIMIT);
            GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                    redis.opsForGeo().radius(PoiService.GEO_KEY, circle, args);
            if (results == null) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>();
            Map<Long, Double> distById = new HashMap<>();
            for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results) {
                long id = Long.parseLong(r.getContent().getName());
                ids.add(id);
                distById.put(id, r.getDistance().getValue() * 1000); // km → m
            }
            List<RankService.Candidate> candidates = new ArrayList<>(ids.size());
            for (PoiEntity p : poiService.listByIds(ids)) {
                candidates.add(toCandidate(p, distById.getOrDefault(p.getPoiId(),
                        GeoUtil.distanceMeters(lng, lat, p.getLng().doubleValue(), p.getLat().doubleValue()))));
            }
            return candidates;
        } catch (Exception e) {
            log.warn("Redis GEO 不可用,降级 DB 兜底: {}", e.getMessage());
            return List.of();
        }
    }

    /** 兜底路径:DB 包围盒(利用 idx_lng_lat) */
    private List<RankService.Candidate> recallFromDb(double lng, double lat, double radiusKm) {
        return poiService.searchNearby(lng, lat, radiusKm, null, null, CANDIDATE_LIMIT).stream()
                .map(p -> toCandidate(p, GeoUtil.distanceMeters(lng, lat,
                        p.getLng().doubleValue(), p.getLat().doubleValue())))
                .toList();
    }

    private RankService.Candidate toCandidate(PoiEntity p, double distanceMeters) {
        return new RankService.Candidate(
                p.getPoiId(), p.getName(), p.getCategory(),
                p.getRating() == null ? 4.0 : p.getRating().doubleValue(),
                p.getPriceAvg(),
                distanceMeters,
                p.getLng().doubleValue(), p.getLat().doubleValue());
    }
}
