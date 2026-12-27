package com.mycompany.teamalarm.ws.protocol;

import com.mycompany.teamalarm.service.ErrorCode;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Gói tin phản hồi Server -> Client cho mỗi {@link WsRequest}.
 */
public class WsResponse {

    private final String type = "RESPONSE";
    private final String requestId;
    private final String action;
    private final boolean ok;
    private final Object data;
    private final WsError error;
    private final OffsetDateTime serverTime;

    private WsResponse(String requestId, String action, boolean ok, Object data, WsError error) {
        this.requestId = requestId;
        this.action = action;
        this.ok = ok;
        this.data = data;
        this.error = error;
        this.serverTime = OffsetDateTime.now();
    }

    public static WsResponse ok(String requestId, String action, Object data) {
        return new WsResponse(requestId, action, true, data, null);
    }

    public static WsResponse error(
            String requestId,
            String action,
            ErrorCode code,
            String message,
            Map<String, Object> details) {
        Map<String, Object> safeDetails = (details == null || details.isEmpty()) ? null : details;
        return new WsResponse(requestId, action, false, null, new WsError(code.name(), message, safeDetails));
    }

    public String getType() {
        return type;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getAction() {
        return action;
    }

    public boolean isOk() {
        return ok;
    }

    public Object getData() {
        return data;
    }

    public WsError getError() {
        return error;
    }

    public OffsetDateTime getServerTime() {
        return serverTime;
    }
}
