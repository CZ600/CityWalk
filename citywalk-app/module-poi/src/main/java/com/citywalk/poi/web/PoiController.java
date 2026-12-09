package com.citywalk.poi.web;

import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.RequireAuth;
import com.citywalk.platform.common.auth.UserRole;
import com.citywalk.poi.domain.PoiEntity;
import com.citywalk.poi.service.PoiService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/v1/pois")
@RequiredArgsConstructor
public class PoiController {

    private final PoiService poiService;

    @RequireAuth(roles = {UserRole.MERCHANT, UserRole.ADMIN})
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody PoiCreateRequest req) {
        PoiEntity poi = new PoiEntity();
        poi.setName(req.name());
        poi.setCategory(req.category());
        poi.setCityCode(req.cityCode());
        poi.setLng(req.lng());
        poi.setLat(req.lat());
        poi.setRating(req.rating());
        poi.setPriceAvg(req.priceAvg());
        return ApiResponse.ok(poiService.create(poi));
    }

    @GetMapping("/{poiId}")
    public ApiResponse<PoiEntity> get(@PathVariable long poiId) {
        return ApiResponse.ok(poiService.getById(poiId));
    }

    @GetMapping
    public ApiResponse<List<PoiEntity>> list(@RequestParam(required = false) String cityCode,
                                             @RequestParam(defaultValue = "1") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(poiService.listByCity(cityCode, page, Math.min(size, 100)));
    }

    public record PoiCreateRequest(
            @NotBlank(message = "地点名称不能为空") String name,
            @NotBlank(message = "类目不能为空") String category,
            @NotBlank(message = "城市码不能为空") String cityCode,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal lng,
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal lat,
            @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal rating,
            Integer priceAvg) {
    }
}
