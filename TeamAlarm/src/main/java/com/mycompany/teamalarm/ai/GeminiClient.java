package com.mycompany.teamalarm.ai;

import com.google.gson.JsonObject;

/**
 * Giao diện gọi mô hình AI trả về JSON có cấu trúc theo responseSchema.
 * Tách riêng để kiểm thử unit/integration 100% không cần kết nối mạng.
 */
public interface GeminiClient {
    JsonObject generateStructuredJson(
            String systemInstruction,
            String userContent,
            JsonObject responseSchema);
}
