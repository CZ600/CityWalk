package com.citywalk.coupon.web;

import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.service.CouponService;
import com.citywalk.platform.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 内部工具接口:AgentScope 查询券库存(ADR-0005 事实来自工具)。
 * 注意路径必须在 /internal/ 前缀下,才会被 InternalTokenFilter 保护。
 */
@RestController
@RequestMapping("/internal/tools/coupon")
@RequiredArgsConstructor
public class InternalCouponToolController {

    private final CouponService couponService;

    @GetMapping("/{templateId}/stock")
    public ApiResponse<Map<String, Object>> stock(@PathVariable long templateId) {
        CouponTemplateEntity t = couponService.getTemplate(templateId);
        return ApiResponse.ok(Map.of(
                "templateId", templateId,
                "title", t.getTitle() == null ? "" : t.getTitle(),
                "discount", t.getDiscount() == null ? 0 : t.getDiscount(),
                "remaining", Math.max(0, t.getTotalStock() - t.getIssuedStock())
        ));
    }
}
