package com.mycompany.teamalarm.web;

import com.mycompany.teamalarm.ws.ClientConnection;
import io.javalin.websocket.WsContext;
import java.util.UUID;

/**
 * Adapter bọc {@link WsContext} của Javalin/Jetty thành {@link ClientConnection}.
 * Đồng bộ ghi frame trên lock riêng từng kết nối để tránh WritePendingException
 * khi nhiều Virtual Thread đẩy thông báo đồng thời.
 */
public final class JavalinWsConnection implements ClientConnection {

    private final String id = UUID.randomUUID().toString();
    private final WsContext ctx;
    private final String remoteAddress;
    private final Object sendLock = new Object();
    private volatile Long authenticatedUserId;

    public JavalinWsConnection(WsContext ctx, String remoteAddress) {
        this.ctx = ctx;
        this.remoteAddress = (remoteAddress != null && !remoteAddress.isBlank()) ? remoteAddress : "unknown";
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public boolean isOpen() {
        return ctx.session != null && ctx.session.isOpen();
    }

    @Override
    public void send(String text) {
        synchronized (sendLock) {
            if (isOpen()) {
                ctx.send(text);
            }
        }
    }

    @Override
    public void close(int code, String reason) {
        synchronized (sendLock) {
            if (isOpen()) {
                ctx.closeSession(code, reason != null ? reason : "");
            }
        }
    }

    @Override
    public String getRemoteAddress() {
        return remoteAddress;
    }

    @Override
    public Long getAuthenticatedUserId() {
        return authenticatedUserId;
    }

    @Override
    public void setAuthenticatedUserId(Long userId) {
        this.authenticatedUserId = userId;
    }
}
