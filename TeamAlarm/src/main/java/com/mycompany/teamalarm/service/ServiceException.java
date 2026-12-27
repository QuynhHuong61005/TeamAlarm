package com.mycompany.teamalarm.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ngoại lệ nghiệp vụ thống nhất của tầng Service kèm mã lỗi {@link ErrorCode} và metadata chi tiết.
 */
public class ServiceException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, Object> details;

    public ServiceException(ErrorCode code, String message) {
        this(code, message, Map.of(), null);
    }

    public ServiceException(ErrorCode code, String message, Map<String, Object> details) {
        this(code, message, details, null);
    }

    public ServiceException(ErrorCode code, String message, Throwable cause) {
        this(code, message, Map.of(), cause);
    }

    public ServiceException(ErrorCode code, String message, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.details = (details == null || details.isEmpty())
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public ErrorCode getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
