package com.mycompany.teamalarm.ai;

/**
 * Ngoại lệ chuẩn hóa khi gọi Gemini API. Thông điệp luôn an toàn (không chứa API key hay raw header).
 */
public class GeminiClientException extends RuntimeException {

    public enum Kind {
        TIMEOUT,
        RATE_LIMITED,
        UPSTREAM_ERROR,
        INVALID_RESPONSE
    }

    private final Kind kind;

    public GeminiClientException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public GeminiClientException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
