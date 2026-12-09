package com.citywalk.platform.common.auth;

import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;

/**
 * 基于 ThreadLocal 的请求级认证上下文。
 * 由 JwtAuthFilter 在请求进入时写入并在 finally 中清理，防止线程池串号与内存泄漏。
 */
public final class AuthContext {

    private static final ThreadLocal<AuthUser> CURRENT = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(AuthUser user) {
        CURRENT.set(user);
    }

    public static AuthUser get() {
        return CURRENT.get();
    }

    public static AuthUser requireCurrent() {
        AuthUser user = CURRENT.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        return user;
    }

    public static long currentUid() {
        return requireCurrent().uid();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
