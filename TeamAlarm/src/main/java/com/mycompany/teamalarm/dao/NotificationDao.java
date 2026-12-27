package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * DAO quản lý bảng notifications:
 * - Lưu thông báo đơn lẻ hoặc theo lô (batch) cho toàn nhóm
 * - Tận dụng Partial Index idx_notifications_undelivered để đẩy bù thông báo khi client kết nối lại WebSocket
 * - Tận dụng Partial Index idx_notifications_unread để đếm và hiển thị thông báo chưa đọc.
 */
public class NotificationDao {

    private final DatabaseManager db;

    public NotificationDao() {
        this(DatabaseManager.getInstance());
    }

    public NotificationDao(DatabaseManager db) {
        this.db = db;
    }

    public Notification insert(Notification notification) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return insert(conn, notification);
        }
    }

    public Notification insert(Connection conn, Notification notification) throws SQLException {
        String sql = """
                INSERT INTO notifications (user_id, event_id, reminder_id, task_id, type, title, message, is_delivered, is_read)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, notification.getUserId());
            JdbcUtil.setNullableLong(ps, 2, notification.getEventId());
            JdbcUtil.setNullableLong(ps, 3, notification.getReminderId());
            JdbcUtil.setNullableLong(ps, 4, notification.getTaskId());
            ps.setString(5, (notification.getType() != null ? notification.getType() : NotificationType.REMINDER).name());
            ps.setString(6, notification.getTitle());
            ps.setString(7, notification.getMessage());
            ps.setBoolean(8, notification.isDelivered());
            ps.setBoolean(9, notification.isRead());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    /**
     * Ghi hàng loạt thông báo cho nhiều thành viên nhóm (kết hợp reWriteBatchedInserts=true của PostgreSQL).
     */
    public List<Notification> insertBatch(Connection conn, List<Notification> notifications) throws SQLException {
        List<Notification> saved = new ArrayList<>(notifications.size());
        for (Notification n : notifications) {
            saved.add(insert(conn, n));
        }
        return saved;
    }

    /**
     * Truy vấn các thông báo chưa được đẩy tới client qua WebSocket (is_delivered = FALSE).
     */
    public List<Notification> findUndeliveredByUser(Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findUndeliveredByUser(conn, userId);
        }
    }

    public List<Notification> findUndeliveredByUser(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT * FROM notifications
                WHERE user_id = ? AND is_delivered = FALSE
                ORDER BY created_at ASC, id ASC
                """;
        List<Notification> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public List<Notification> findRecentByUser(Long userId, int limit, boolean unreadOnly) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findRecentByUser(conn, userId, limit, unreadOnly);
        }
    }

    public List<Notification> findRecentByUser(Connection conn, Long userId, int limit, boolean unreadOnly) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT * FROM notifications WHERE user_id = ?");
        if (unreadOnly) {
            sql.append(" AND is_read = FALSE");
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ?");

        List<Notification> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, userId);
            ps.setInt(2, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public long countUnread(Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return countUnread(conn, userId);
        }
    }

    public long countUnread(Connection conn, Long userId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public boolean markDelivered(Long notificationId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return markDelivered(conn, notificationId);
        }
    }

    public boolean markDelivered(Connection conn, Long notificationId) throws SQLException {
        String sql = "UPDATE notifications SET is_delivered = TRUE WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, notificationId);
            return ps.executeUpdate() > 0;
        }
    }

    public int markDeliveredBatch(List<Long> notificationIds) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return markDeliveredBatch(conn, notificationIds);
        }
    }

    public int markDeliveredBatch(Connection conn, List<Long> notificationIds) throws SQLException {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        String sql = "UPDATE notifications SET is_delivered = TRUE WHERE id = ANY (?)";
        Array pgArray = conn.createArrayOf("bigint", notificationIds.toArray(Long[]::new));
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setArray(1, pgArray);
            return ps.executeUpdate();
        } finally {
            pgArray.free();
        }
    }

    public boolean markRead(Long notificationId, Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return markRead(conn, notificationId, userId);
        }
    }

    public boolean markRead(Connection conn, Long notificationId, Long userId) throws SQLException {
        String sql = "UPDATE notifications SET is_read = TRUE, is_delivered = TRUE WHERE id = ? AND user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, notificationId);
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public int markAllRead(Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return markAllRead(conn, userId);
        }
    }

    public int markAllRead(Connection conn, Long userId) throws SQLException {
        String sql = "UPDATE notifications SET is_read = TRUE, is_delivered = TRUE WHERE user_id = ? AND is_read = FALSE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            return ps.executeUpdate();
        }
    }

    private static Notification mapRow(ResultSet rs) throws SQLException {
        Notification n = new Notification();
        n.setId(rs.getLong("id"));
        n.setUserId(rs.getLong("user_id"));
        n.setEventId(JdbcUtil.getNullableLong(rs, "event_id"));
        n.setReminderId(JdbcUtil.getNullableLong(rs, "reminder_id"));
        n.setTaskId(JdbcUtil.getNullableLong(rs, "task_id"));
        n.setType(NotificationType.valueOf(rs.getString("type")));
        n.setTitle(rs.getString("title"));
        n.setMessage(rs.getString("message"));
        n.setDelivered(rs.getBoolean("is_delivered"));
        n.setRead(rs.getBoolean("is_read"));
        n.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        return n;
    }
}
