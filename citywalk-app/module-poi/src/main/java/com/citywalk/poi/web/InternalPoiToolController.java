package com.citywalk.poi.web;

import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.util.GeoUtil;
import com.citywalk.poi.domain.PoiEntity;
import com.citywalk.poi.service.PoiService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 内部工具接口:供 AgentScope(agent-service)以服务账号调用(ADR-0009)。
 * 由 InternalTokenFilter 校验 X-Internal-Token,仅开放只读。
 * 工具返回结构化数据,模型不接触数据库——「事实来自工具」(ADR-0005)。
 */
@RestController
@RequestMapping("/internal/tools/poi")
@RequiredArgsConstructor
public class InternalPoiToolController {

    private final PoiService poiService;

    @GetMapping("/search")
    public ApiResponse<List<PoiBrief>> search(@RequestParam double lng,
                                              @RequestParam double lat,
                                              @RequestParam(defaultValue = "3") double radiusKm,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(defaultValue = "10") int limit) {
        List<PoiEntity> pois = poiService.searchNearby(lng, lat, radiusKm, keyword, category,
                Math.min(Math.max(limit, 1), 50));
        List<PoiBrief> result = pois.stream().map(p -> new PoiBrief(
                p.getPoiId(),
                p.getName(),
                p.getCategory(),
                p.getRating(),
                p.getPriceAvg(),
                Math.round(GeoUtil.distanceMeters(lng, lat, p.getLng().doubleValue(), p.getLat().doubleValue())),
                p.getLng(),
                p.getLat()
        )).toList();
        return ApiResponse.ok(result);
    }

    @GetMapping("/{poiId}")
    public ApiResponse<PoiEntity> detail(@PathVariable long poiId) {
        return ApiResponse.ok(poiService.getById(poiId));
    }

    /** 工具返回的紧凑结构,字段名即模型可见的语义 */
    public record PoiBrief(Long poiId, String name, String category,
                           java.math.BigDecimal rating, Integer priceAvg,
                           long distanceMeters, java.math.BigDecimal lng, java.math.BigDecimal lat) {
    }
}
