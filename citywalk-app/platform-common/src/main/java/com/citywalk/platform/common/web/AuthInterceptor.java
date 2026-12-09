package com.citywalk.platform.common.web;

import com.citywalk.platform.common.auth.AuthContext;
import com.citywalk.platform.common.auth.AuthUser;
import com.citywalk.platform.common.auth.RequireAuth;
import com.citywalk.platform.common.auth.UserRole;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;

/**
 * 基于 @RequireAuth 的登录态与 RBAC 角色拦截器。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RequireAuth requireAuth = method.getMethodAnnotation(RequireAuth.class);
        if (requireAuth == null) {
            requireAuth = method.getBeanType().getAnnotation(RequireAuth.class);
        }
        if (requireAuth == null) {
            return true;
        }

        AuthUser user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }

        UserRole[] allowed = requireAuth.roles();
        if (allowed.length > 0 && Arrays.stream(allowed).noneMatch(r -> r == user.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号角色无权执行该操作");
        }
        return true;
    }
}
