package com.mycompany.teamalarm.ws.protocol;

import java.util.Map;

/**
 * Thông tin lỗi chuẩn hóa trong gói tin {@link WsResponse}.
 */
public record WsError(String code, String message, Map<String, Object> details) {
}
