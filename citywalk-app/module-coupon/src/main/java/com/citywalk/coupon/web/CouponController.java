package com.citywalk.coupon.web;

import com.citywalk.coupon.domain.CouponTemplateEntity;
import com.citywalk.coupon.service.CouponService;
import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.AuthContext;
import com.citywalk.platform.common.auth.RequireAuth;
import com.citywalk.platform.common.auth.UserRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/v1/coupons")
@RequiredArgsConstructor
public class CouponController {

    private final CouponService couponService;

    @RequireAuth(roles = {UserRole.MERCHANT, UserRole.ADMIN})
    @PostMapping("/templates")
    public ApiResponse<Long> createTemplate(@Valid @RequestBody TemplateRequest req) {
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setPoiId(req.poiId());
        t.setTitle(req.title());
        t.setDiscount(req.discount());
        t.setThreshold(req.threshold());
        t.setTotalStock(req.totalStock());
        t.setPerUser(req.perUser());
        t.setBeginAt(req.beginAt());
        t.setEndAt(req.endAt());
        return ApiResponse.ok(couponService.createTemplate(t));
    }

    @GetMapping("/templates")
    public ApiResponse<List<CouponTemplateEntity>> list(@RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(couponService.listTemplates(page, Math.min(size, 100)));
    }

    @RequireAuth
    @PostMapping("/claim")
    public ApiResponse<Long> claim(@Valid @RequestBody ClaimRequest req) {
        return ApiResponse.ok(couponService.claim(AuthContext.currentUid(), req.templateId()));
    }

    /** 商户核销:券码 + 门店校验,CAS 防并发双花(docs/03 §2.5) */
    @RequireAuth(roles = {UserRole.MERCHANT, UserRole.ADMIN})
    @PostMapping("/verify")
    public ApiResponse<Long> verify(@Valid @RequestBody VerifyRequest req) {
        return ApiResponse.ok(couponService.verify(req.poiId(), req.verifyCode()));
    }

    public record TemplateRequest(
            @NotNull(message = "poiId 不能为空") Long poiId,
            @NotBlank(message = "券标题不能为空") String title,
            @Min(value = 1, message = "优惠面额必须大于 0") Integer discount,
            @Min(value = 0, message = "使用门槛不能为负数") Integer threshold,
            @NotNull(message = "总库存不能为空") @Min(value = 1, message = "总库存至少为 1") Integer totalStock,
            @Min(value = 1, message = "每人限领至少为 1") Integer perUser,
            LocalDateTime beginAt,
            LocalDateTime endAt) {
    }

    public record ClaimRequest(@NotNull(message = "templateId 不能为空") Long templateId) {
    }

    public record VerifyRequest(
            @NotNull(message = "poiId 不能为空") Long poiId,
            @NotBlank(message = "核销码不能为空") String verifyCode) {
    }
}
