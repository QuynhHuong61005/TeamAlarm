package com.mycompany.teamalarm.ws;

import com.mycompany.teamalarm.util.JsonUtil;
import com.mycompany.teamalarm.ws.protocol.WsPush;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Quản lý phiên WebSocket đa thiết bị / nhiều tab (Map<userId, Set<ClientConnection>>) an toàn đa luồng.
 * Đồng bộ hóa chặt trên lock nội bộ khi bind/unbind để tính chính xác trạng thái Presence (0 -> 1 và 1 -> 0).
 */
public class SessionRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(SessionRegistry.class);
    private static final int CLOSE_CODE_FORCE_LOGOUT = 4001;

    private final Object lock = new Object();
    private final Map<Long, Set<ClientConnection>> userSessions = new HashMap<>();
    private final Map<ClientConnection, Long> socketToUser = new HashMap<>();

    public record BindResult(boolean becameOnline, Long previousUserId, boolean previousBecameOffline) {
    }

    public record UnbindResult(Long userId, boolean becameOffline) {
    }

    public BindResult bind(ClientConnection conn, Long userId) {
        if (conn == null || userId == null) {
            return new BindResult(false, null, false);
        }
        synchronized (lock) {
            Long prevUserId = socketToUser.get(conn);
            if (userId.equals(prevUserId)) {
                return new BindResult(false, null, false);
            }

            boolean prevBecameOffline = false;
            if (prevUserId != null) {
                prevBecameOffline = removeSocketLocked(prevUserId, conn);
            }

            socketToUser.put(conn, userId);
            Set<ClientConnection> sockets = userSessions.computeIfAbsent(userId, k -> new HashSet<>());
            boolean becameOnline = sockets.isEmpty();
            sockets.add(conn);

            return new BindResult(becameOnline, prevUserId, prevBecameOffline);
        }
    }

    public UnbindResult unbind(ClientConnection conn) {
        if (conn == null) {
            return new UnbindResult(null, false);
        }
        synchronized (lock) {
            Long userId = socketToUser.remove(conn);
            if (userId == null) {
                return new UnbindResult(null, false);
            }
            boolean becameOffline = removeSocketLocked(userId, conn);
            return new UnbindResult(userId, becameOffline);
        }
    }

    private boolean removeSocketLocked(Long userId, ClientConnection conn) {
        Set<ClientConnection> sockets = userSessions.get(userId);
        if (sockets == null) {
            return false;
        }
        sockets.remove(conn);
        if (sockets.isEmpty()) {
            userSessions.remove(userId);
            return true;
        }
        return false;
    }

    public Long getUserId(ClientConnection conn) {
        if (conn == null) {
            return null;
        }
        synchronized (lock) {
            return socketToUser.get(conn);
        }
    }

    public int getActiveConnectionCount() {
        synchronized (lock) {
            return socketToUser.size();
        }
    }

    public boolean isOnline(Long userId) {
        if (userId == null) {
            return false;
        }
        synchronized (lock) {
            Set<ClientConnection> sockets = userSessions.get(userId);
            return sockets != null && !sockets.isEmpty();
        }
    }

    public Set<Long> getOnlineUserIds(Collection<Long> candidateIds) {
        Set<Long> online = new LinkedHashSet<>();
        if (candidateIds == null || candidateIds.isEmpty()) {
            return online;
        }
        synchronized (lock) {
            for (Long uid : candidateIds) {
                Set<ClientConnection> sockets = userSessions.get(uid);
                if (sockets != null && !sockets.isEmpty()) {
                    online.add(uid);
                }
            }
        }
        return online;
    }

    public boolean sendRaw(ClientConnection conn, String json) {
        if (conn == null || !conn.isOpen()) {
            return false;
        }
        try {
            conn.send(json);
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Lỗi khi gửi frame WebSocket: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Gửi gói JSON tới toàn bộ tab đang mở của userId.
     * Trả về true nếu có ít nhất 1 socket nhận thành công.
     */
    public boolean sendToUser(Long userId, String json) {
        List<ClientConnection> snapshot;
        synchronized (lock) {
            Set<ClientConnection> sockets = userSessions.get(userId);
            if (sockets == null || sockets.isEmpty()) {
                return false;
            }
            snapshot = new ArrayList<>(sockets);
        }

        boolean deliveredAny = false;
        for (ClientConnection ws : snapshot) {
            if (sendRaw(ws, json)) {
                deliveredAny = true;
            }
        }
        return deliveredAny;
    }

    public boolean sendPush(Long userId, String event, Object data) {
        return sendToUser(userId, JsonUtil.toJson(WsPush.of(event, data)));
    }

    public void broadcastPush(Collection<Long> userIds, String event, Object data) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        String json = JsonUtil.toJson(WsPush.of(event, data));
        for (Long uid : userIds) {
            sendToUser(uid, json);
        }
    }

    /**
     * Đẩy FORCE_LOGOUT, gỡ toàn bộ session khỏi registry trước rồi mới đóng socket
     * (để callback onClose không phát trùng PRESENCE_CHANGED).
     */
    public boolean forceLogoutUser(Long userId, String reason, String message) {
        List<ClientConnection> snapshot;
        synchronized (lock) {
            Set<ClientConnection> removed = userSessions.remove(userId);
            if (removed == null || removed.isEmpty()) {
                return false;
            }
            snapshot = new ArrayList<>(removed);
            for (ClientConnection ws : snapshot) {
                socketToUser.remove(ws);
            }
        }

        String pushJson = JsonUtil.toJson(WsPush.of("FORCE_LOGOUT", Map.of(
                "reason", reason,
                "message", message
        )));
        for (ClientConnection ws : snapshot) {
            sendRaw(ws, pushJson);
            safeClose(ws, CLOSE_CODE_FORCE_LOGOUT, reason);
        }
        return true;
    }

    /**
     * Đẩy FORCE_LOGOUT và đóng mọi tab/thiết bị khác của user (giữ nguyên keepConn).
     */
    public void closeOtherSessions(Long userId, ClientConnection keepConn, String reason, String message) {
        closeOtherSessionsById(userId, keepConn != null ? keepConn.getId() : null, reason, message);
    }

    /**
     * Đẩy FORCE_LOGOUT và đóng mọi tab/thiết bị khác của user (giữ nguyên keepConnectionId nếu khớp).
     */
    public void closeOtherSessionsById(Long userId, String keepConnectionId, String reason, String message) {
        List<ClientConnection> toClose = new ArrayList<>();
        synchronized (lock) {
            Set<ClientConnection> sockets = userSessions.get(userId);
            if (sockets == null || sockets.isEmpty()) {
                return;
            }
            for (ClientConnection ws : new ArrayList<>(sockets)) {
                if (keepConnectionId == null || !keepConnectionId.equals(ws.getId())) {
                    sockets.remove(ws);
                    socketToUser.remove(ws);
                    toClose.add(ws);
                }
            }
            if (sockets.isEmpty()) {
                userSessions.remove(userId);
            }
        }

        if (toClose.isEmpty()) {
            return;
        }
        String pushJson = JsonUtil.toJson(WsPush.of("FORCE_LOGOUT", Map.of(
                "reason", reason,
                "message", message
        )));
        for (ClientConnection ws : toClose) {
            sendRaw(ws, pushJson);
            safeClose(ws, CLOSE_CODE_FORCE_LOGOUT, reason);
        }
    }

    private static void safeClose(ClientConnection ws, int code, String reason) {
        try {
            if (ws.isOpen()) {
                ws.close(code, reason);
            }
        } catch (RuntimeException e) {
            LOG.debug("Lỗi nhỏ khi đóng WebSocket: {}", e.getMessage());
        }
    }
}
