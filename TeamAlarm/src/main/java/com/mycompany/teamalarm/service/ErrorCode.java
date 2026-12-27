package com.mycompany.teamalarm.service;

/**
 * Mã lỗi nghiệp vụ chuẩn hóa trả về cho tầng giao tiếp JSON / WebSocket.
 */
public enum ErrorCode {
    UNAUTHORIZED,
    ACCOUNT_LOCKED,
    FORBIDDEN,
    NOT_FOUND,
    VALIDATION_ERROR,
    DUPLICATE_CONFLICT,
    VERSION_CONFLICT,
    RATE_LIMITED,
    AI_UNAVAILABLE,
    SERVICE_UNAVAILABLE,
    INTERNAL_ERROR
}
