package com.citywalk.feed.service;

import com.citywalk.feed.cache.NearbyResultCache;
import com.citywalk.feed.rank.RankService;
import com.citywalk.poi.domain.PoiEntity;
import com.citywalk.poi.service.PoiService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 附近流编排测试:缓存 key 正确委托、GEO 拿不到候选时 DB 兜底、排序截断。
 */
@ExtendWith(MockitoExtension.class)
class NearbyServiceTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private GeoOperations<String, String> geoOps;
    @Mock
    private PoiService poiService;
    @Mock
    private RankService rankService;
    @Mock
    private NearbyResultCache resultCache;

    @Test
    @DisplayName("GEO 无候选 → DB 兜底召回 → 排序 → 截断 limit")
    void geoEmptyFallsBackToDb() {
        when(redis.opsForGeo()).thenReturn(geoOps);
        when(geoOps.radius(anyString(), any(Circle.class),
                any(RedisGeoCommands.GeoRadiusCommandArgs.class))).thenReturn(null);
        when(resultCache.getOrLoad(anyString(), any())).thenAnswer(inv -> {
            Supplier<List<RankService.RankedItem>> loader = inv.getArgument(1);
            return loader.get();
        });

        PoiEntity p = new PoiEntity();
        p.setPoiId(1L);
        p.setName("咖啡-1");
        p.setCategory("咖啡");
        p.setLng(new BigDecimal("121.4740"));
        p.setLat(new BigDecimal("31.2305"));
        p.setRating(new BigDecimal("4.5"));
        when(poiService.searchNearby(anyDouble(), anyDouble(), anyDouble(), any(), any(), eq(200)))
                .thenReturn(List.of(p));
        when(rankService.rank(any())).thenReturn(List.of(
                new RankService.RankedItem(
                        new RankService.Candidate(1L, "咖啡-1", "咖啡", 4.5, null, 120.0, 121.4740, 31.2305),
                        0.9)));

        NearbyService service = new NearbyService(redis, poiService, rankService, resultCache);
        List<RankService.RankedItem> result = service.nearby(121.4737, 31.2304, 1.5, 20);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).candidate().poiId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("缓存层收到网格化的 key,lng/lat/radius/limit 参与分组")
    void delegatesWithGridKey() {
        when(resultCache.getOrLoad(anyString(), any())).thenReturn(List.of());

        NearbyService service = new NearbyService(redis, poiService, rankService, resultCache);
        service.nearby(121.4737, 31.2304, 1.5, 20);

        // key 由 buildKey 生成:网格化后的 lng/lat/半径档/limit 都在里面
        org.mockito.ArgumentCaptor<String> keyCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(resultCache).getOrLoad(keyCaptor.capture(), any());
        assertThat(keyCaptor.getValue())
                .isEqualTo(NearbyResultCache.buildKey(121.4737, 31.2304, 1.5, 20));
    }
}
