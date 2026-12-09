package com.citywalk.poi.service;

import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.platform.common.util.GeoUtil;
import com.citywalk.poi.cache.PoiDetailCache;
import com.citywalk.poi.domain.PoiEntity;
import com.citywalk.poi.mapper.PoiMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

/**
 * POI 服务:写路径同步维护 Redis GEO 索引(ADR-0002 的单机简化版)。
 * GEO 索引挂了不影响写入,只影响附近召回走 DB 兜底——降级优先,故障不放大。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PoiService {

    /** Redis GEO 集合:member=poiId, score 位置为 (lng, lat) */
    public static final String GEO_KEY = "poi:geo";

    private final PoiMapper poiMapper;
    private final StringRedisTemplate redis;
    private final PoiDetailCache detailCache;

    public long create(PoiEntity poi) {
        if (poi.getStatus() == null) {
            poi.setStatus(1);
        }
        poiMapper.insert(poi);
        try {
            redis.opsForGeo().add(GEO_KEY,
                    new Point(poi.getLng().doubleValue(), poi.getLat().doubleValue()),
                    String.valueOf(poi.getPoiId()));
        } catch (Exception e) {
            log.warn("GEO 索引写入失败(不影响主流程,可由对账任务补): {}", e.getMessage());
        }
        // 新 id 进布隆:增量覆盖,全量由 BloomWarmupTask 兜底(W3)
        detailCache.addToBloom(poi.getPoiId());
        return poi.getPoiId();
    }

    /**
     * 点查走三级链(W3):布隆(防穿透)→ 详情缓存(TTL 抖动防雪崩 + SETNX 单飞防击穿)→ DB。
     */
    public PoiEntity getById(long poiId) {
        PoiEntity poi = detailCache.get(poiId, () -> poiMapper.selectById(poiId));
        if (poi == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "POI 不存在");
        }
        return poi;
    }

    public List<PoiEntity> listByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return poiMapper.selectBatchIds(ids);
    }

    public List<PoiEntity> listByCity(String cityCode, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        return poiMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<PoiEntity>()
                .eq(cityCode != null && !cityCode.isBlank(), PoiEntity::getCityCode, cityCode)
                .orderByDesc(PoiEntity::getPoiId)
                .last("LIMIT " + size + " OFFSET " + offset));
    }

    /**
     * 包围盒 + Haversine 精筛的附近检索(DB 兜底路径)。
     * 包围盒由索引扛量,精筛与排序在内存完成。
     */
    public List<PoiEntity> searchNearby(double lng, double lat, double radiusKm,
                                        String keyword, String category, int limit) {
        double latDelta = radiusKm / 111.0;
        double lngDelta = radiusKm / (111.0 * Math.max(0.2, Math.cos(Math.toRadians(lat))));
        List<PoiEntity> candidates = poiMapper.searchInBox(
                lng - lngDelta, lng + lngDelta, lat - latDelta, lat + latDelta, limit * 5);

        return candidates.stream()
                .filter(p -> GeoUtil.distanceMeters(lng, lat,
                        p.getLng().doubleValue(), p.getLat().doubleValue()) <= radiusKm * 1000)
                .filter(p -> category == null || category.isBlank()
                        || category.equals(p.getCategory()))
                .filter(p -> keyword == null || keyword.isBlank()
                        || p.getName().contains(keyword))
                .sorted(Comparator.comparingDouble(p ->
                        GeoUtil.distanceMeters(lng, lat, p.getLng().doubleValue(), p.getLat().doubleValue())))
                .limit(limit)
                .toList();
    }
}
