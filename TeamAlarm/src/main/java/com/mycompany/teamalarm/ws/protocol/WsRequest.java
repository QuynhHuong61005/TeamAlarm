package com.mycompany.teamalarm.ws.protocol;

import com.google.gson.JsonObject;

/**
 * Gói tin yêu cầu Client -> Server qua WebSocket.
 */
public class WsRequest {

    private String requestId;
    private String action;
    private JsonObject payload;

    public WsRequest() {
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public JsonObject getPayload() {
        return payload;
    }

    public void setPayload(JsonObject payload) {
        this.payload = payload;
    }
}
