package com.citywalk.platform.common.api;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.slf4j.MDC;

/**
 * 统一返回体(docs/07 §4.1)。
 * traceId 取自 MDC,由 TraceIdFilter 注入,保证每条响应可追溯。
 */
@Getter
@AllArgsConstructor
public class ApiResponse<T> {

    private final String code;
    private final String message;
    private final T data;
    private final String traceId;

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", "success", data, MDC.get("traceId"));
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> error(String code, String message) {
        return new ApiResponse<>(code, message, null, MDC.get("traceId"));
    }
}
