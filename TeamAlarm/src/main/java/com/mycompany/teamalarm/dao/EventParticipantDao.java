package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.EventParticipant;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * DAO quản lý bảng event_participants:
 * - Gán người tham gia cá nhân hoặc tự động thêm toàn bộ thành viên nhóm
 * - Phản hồi RSVP (ACCEPTED, DECLINED, TENTATIVE, PENDING) và thống kê
 * - Lọc danh sách người nhận nhắc nhở (tất cả người tham gia ACTIVE trừ người đã DECLINED).
 */
public class EventParticipantDao {

    private final DatabaseManager db;

    public EventParticipantDao() {
        this(DatabaseManager.getInstance());
    }

    public EventParticipantDao(DatabaseManager db) {
        this.db = db;
    }

    public void upsertParticipant(Long eventId, Long userId, RsvpStatus status) throws SQLException {
        try (Connection conn = db.getConnection()) {
            upsertParticipant(conn, eventId, userId, status);
        }
    }

    public void upsertParticipant(Connection conn, Long eventId, Long userId, RsvpStatus status) throws SQLException {
        String sql = """
                INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at)
                VALUES (?, ?, ?, CASE WHEN ? = 'PENDING' THEN NULL ELSE NOW() END)
                ON CONFLICT (event_id, user_id) DO UPDATE SET
                    rsvp_status  = EXCLUDED.rsvp_status,
                    responded_at = EXCLUDED.responded_at
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, userId);
            ps.setString(3, status.name());
            ps.setString(4, status.name());
            ps.executeUpdate();
        }
    }

    /**
     * Đưa toàn bộ thành viên của nhóm vào sự kiện nhóm (người tạo mặc định ACCEPTED, các thành viên khác PENDING).
     */
    public int addAllGroupMembersToEvent(Long eventId, Long groupId, Long creatorId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return addAllGroupMembersToEvent(conn, eventId, groupId, creatorId);
        }
    }

    public int addAllGroupMembersToEvent(Connection conn, Long eventId, Long groupId, Long creatorId) throws SQLException {
        String sql = """
                INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at)
                SELECT ?, gm.user_id,
                       CASE WHEN gm.user_id = ? THEN 'ACCEPTED' ELSE 'PENDING' END,
                       CASE WHEN gm.user_id = ? THEN NOW() ELSE NULL END
                FROM group_members gm
                WHERE gm.group_id = ?
                ON CONFLICT (event_id, user_id) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, creatorId);
            ps.setLong(3, creatorId);
            ps.setLong(4, groupId);
            return ps.executeUpdate();
        }
    }

    /**
     * Đồng bộ thành viên mới vào nhóm: tự động thêm PENDING RSVP cho mọi lịch nhóm chưa diễn ra
     * (status = 'SCHEDULED' AND start_time > NOW()).
     */
    public int addUserToFutureGroupEvents(Long groupId, Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return addUserToFutureGroupEvents(conn, groupId, userId);
        }
    }

    public int addUserToFutureGroupEvents(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                INSERT INTO event_participants (event_id, user_id, rsvp_status, responded_at)
                SELECT e.id, ?, 'PENDING', NULL
                FROM events e
                WHERE e.group_id = ?
                  AND e.status = 'SCHEDULED'
                  AND e.start_time > NOW()
                ON CONFLICT (event_id, user_id) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, groupId);
            return ps.executeUpdate();
        }
    }

    /**
     * Đồng bộ khi thành viên rời/bị xóa khỏi nhóm: gỡ khỏi event_participants của mọi lịch nhóm chưa diễn ra
     * để không nhận nhắc nhở trái phép nữa.
     */
    public int removeUserFromFutureGroupEvents(Long groupId, Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return removeUserFromFutureGroupEvents(conn, groupId, userId);
        }
    }

    public int removeUserFromFutureGroupEvents(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                DELETE FROM event_participants ep
                USING events e
                WHERE ep.event_id = e.id
                  AND ep.user_id = ?
                  AND e.group_id = ?
                  AND e.status = 'SCHEDULED'
                  AND e.start_time > NOW()
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, groupId);
            return ps.executeUpdate();
        }
    }

    public boolean updateRsvp(Long eventId, Long userId, RsvpStatus newStatus) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateRsvp(conn, eventId, userId, newStatus);
        }
    }

    public boolean updateRsvp(Connection conn, Long eventId, Long userId, RsvpStatus newStatus) throws SQLException {
        String sql = """
                UPDATE event_participants
                SET rsvp_status = ?,
                    responded_at = CASE WHEN ? = 'PENDING' THEN NULL ELSE NOW() END
                WHERE event_id = ? AND user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newStatus.name());
            ps.setString(2, newStatus.name());
            ps.setLong(3, eventId);
            ps.setLong(4, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public List<EventParticipant> findByEventId(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByEventId(conn, eventId);
        }
    }

    public List<EventParticipant> findByEventId(Connection conn, Long eventId) throws SQLException {
        String sql = """
                SELECT ep.*, u.username, u.full_name, u.email, u.avatar_url
                FROM event_participants ep
                JOIN users u ON u.id = ep.user_id
                WHERE ep.event_id = ?
                ORDER BY CASE ep.rsvp_status
                    WHEN 'ACCEPTED'  THEN 1
                    WHEN 'TENTATIVE' THEN 2
                    WHEN 'PENDING'   THEN 3
                    WHEN 'DECLINED'  THEN 4
                    ELSE 5
                END, u.full_name ASC
                """;
        List<EventParticipant> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    /**
     * Lấy danh sách người dùng sẽ nhận thông báo nhắc nhở của sự kiện:
     * bao gồm tất cả người tham gia đang ACTIVE trừ những người đã bấm Từ chối (DECLINED),
     * đồng thời đảm bảo chủ nhân của lịch cá nhân luôn nhận được nhắc nhở.
     */
    public List<User> findReminderRecipients(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findReminderRecipients(conn, eventId);
        }
    }

    public List<User> findReminderRecipients(Connection conn, Long eventId) throws SQLException {
        String sql = """
                SELECT u.*
                FROM event_participants ep
                JOIN users u ON u.id = ep.user_id
                WHERE ep.event_id = ?
                  AND ep.rsvp_status <> 'DECLINED'
                  AND u.status = 'ACTIVE'
                UNION
                SELECT u.*
                FROM events e
                JOIN users u ON u.id = e.created_by
                WHERE e.id = ?
                  AND e.group_id IS NULL
                  AND u.status = 'ACTIVE'
                ORDER BY id ASC
                """;
        List<User> recipients = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    recipients.add(UserDao.mapRow(rs));
                }
            }
        }
        return recipients;
    }

    public Map<RsvpStatus, Integer> countRsvpStats(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return countRsvpStats(conn, eventId);
        }
    }

    public Map<RsvpStatus, Integer> countRsvpStats(Connection conn, Long eventId) throws SQLException {
        Map<RsvpStatus, Integer> stats = new EnumMap<>(RsvpStatus.class);
        for (RsvpStatus st : RsvpStatus.values()) {
            stats.put(st, 0);
        }
        String sql = """
                SELECT rsvp_status, COUNT(*) AS cnt
                FROM event_participants
                WHERE event_id = ?
                GROUP BY rsvp_status
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    stats.put(RsvpStatus.valueOf(rs.getString("rsvp_status")), rs.getInt("cnt"));
                }
            }
        }
        return stats;
    }

    private static EventParticipant mapJoinedRow(ResultSet rs) throws SQLException {
        EventParticipant ep = new EventParticipant();
        ep.setEventId(rs.getLong("event_id"));
        ep.setUserId(rs.getLong("user_id"));
        ep.setRsvpStatus(RsvpStatus.valueOf(rs.getString("rsvp_status")));
        ep.setRespondedAt(JdbcUtil.getOffsetDateTime(rs, "responded_at"));
        ep.setUsername(rs.getString("username"));
        ep.setFullName(rs.getString("full_name"));
        ep.setEmail(rs.getString("email"));
        ep.setAvatarUrl(rs.getString("avatar_url"));
        return ep;
    }
}
