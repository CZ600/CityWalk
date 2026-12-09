package com.citywalk.platform.common.exception;

import lombok.Getter;

/**
 * 业务异常:携带错误码,由 GlobalExceptionHandler 统一转换为 ApiResponse。
 * 领域代码禁止吞异常或直接向客户端抛系统异常。
 */
@Getter
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;

    public BizException(String message) {
        this(ErrorCode.BIZ_ERROR, message);
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
