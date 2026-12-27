package com.mycompany.teamalarm.ws.protocol;

import java.time.OffsetDateTime;

/**
 * Gói tin đẩy 1 chiều thời gian thực Server -> Client qua WebSocket.
 */
public class WsPush {

    private final String type = "PUSH";
    private final String event;
    private final Object data;
    private final OffsetDateTime serverTime;

    private WsPush(String event, Object data) {
        this.event = event;
        this.data = data;
        this.serverTime = OffsetDateTime.now();
    }

    public static WsPush of(String event, Object data) {
        return new WsPush(event, data);
    }

    public String getType() {
        return type;
    }

    public String getEvent() {
        return event;
    }

    public Object getData() {
        return data;
    }

    public OffsetDateTime getServerTime() {
        return serverTime;
    }
}
