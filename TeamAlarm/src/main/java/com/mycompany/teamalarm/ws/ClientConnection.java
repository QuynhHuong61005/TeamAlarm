package com.mycompany.teamalarm.ws;

/**
 * Abstraction độc lập tầng vận chuyển cho kết nối WebSocket (dùng chung cho Javalin/Jetty và mock test).
 */
public interface ClientConnection {

    String getId();

    boolean isOpen();

    void send(String text);

    void close(int code, String reason);

    String getRemoteAddress();

    Long getAuthenticatedUserId();

    void setAuthenticatedUserId(Long userId);
}
