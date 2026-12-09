package com.citywalk.platform.common.exception;

import lombok.Getter;

@Getter
public enum ErrorCode {

    OK("OK", 200),
    BAD_PARAM("BAD_PARAM", 400),
    UNAUTHORIZED("UNAUTHORIZED", 401),
    FORBIDDEN("FORBIDDEN", 403),
    NOT_FOUND("NOT_FOUND", 404),
    BIZ_ERROR("BIZ_ERROR", 400),
    INTERNAL_ERROR("INTERNAL_ERROR", 500);

    private final String code;
    private final int httpStatus;

    ErrorCode(String code, int httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }
}
