package com.citywalk.platform.common.auth;

import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;

public enum UserRole {
    USER,
    MERCHANT,
    ADMIN;

    public static UserRole fromString(String value) {
        if (value == null || value.isBlank()) {
            return USER;
        }
        try {
            return UserRole.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException(ErrorCode.BAD_PARAM, "不支持的用户角色: " + value);
        }
    }
}
