package com.citywalk.user.web;

import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.AuthContext;
import com.citywalk.platform.common.auth.AuthUser;
import com.citywalk.platform.common.auth.RequireAuth;
import com.citywalk.platform.common.auth.UserRole;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.user.domain.UserEntity;
import com.citywalk.user.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @PostMapping("/register")
    public ApiResponse<UserService.AuthResult> register(@Valid @RequestBody RegisterRequest req) {
        return ApiResponse.ok(userService.register(
                req.phone(), req.password(), req.nickname(), req.cityCode(), req.role()));
    }

    @PostMapping("/login")
    public ApiResponse<UserService.AuthResult> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok(userService.login(req.phone(), req.password()));
    }

    @RequireAuth
    @GetMapping("/me")
    public ApiResponse<UserEntity> me() {
        return ApiResponse.ok(userService.getByUid(AuthContext.currentUid()));
    }

    @RequireAuth
    @GetMapping("/{uid}")
    public ApiResponse<UserEntity> get(@PathVariable long uid) {
        AuthUser current = AuthContext.requireCurrent();
        if (current.uid() != uid && current.role() != UserRole.ADMIN) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人信息");
        }
        return ApiResponse.ok(userService.getByUid(uid));
    }

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "1\\d{10}", message = "手机号格式不正确") String phone,
            @NotBlank @Size(min = 6, max = 64, message = "密码长度需在 6-64 位之间") String password,
            @Size(max = 64, message = "昵称不能超过 64 个字符") String nickname,
            String cityCode,
            String role) {
    }

    public record LoginRequest(
            @NotBlank @Pattern(regexp = "1\\d{10}", message = "手机号格式不正确") String phone,
            @NotBlank(message = "密码不能为空") String password) {
    }
}
