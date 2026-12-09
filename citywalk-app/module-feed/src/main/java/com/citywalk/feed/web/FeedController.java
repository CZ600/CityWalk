package com.citywalk.feed.web;

import com.citywalk.feed.rank.RankService;
import com.citywalk.feed.service.NearbyService;
import com.citywalk.platform.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 附近流(核心读链路,docs/01 §3:P99 < 120ms 的目标在 W5 压测验证) */
@RestController
@RequestMapping("/v1/feed")
@RequiredArgsConstructor
public class FeedController {

    private final NearbyService nearbyService;

    @GetMapping("/nearby")
    public ApiResponse<List<RankService.RankedItem>> nearby(
            @RequestParam double lng,
            @RequestParam double lat,
            @RequestParam(defaultValue = "3") double radiusKm,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(nearbyService.nearby(lng, lat, radiusKm, Math.min(Math.max(limit, 1), 50)));
    }
}
