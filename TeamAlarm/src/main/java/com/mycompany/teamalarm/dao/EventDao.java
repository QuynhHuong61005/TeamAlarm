package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.TaskStatus;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * DAO quản lý bảng events:
 * - Hỗ trợ Optimistic Locking (WHERE id = ? AND version = ?)
 * - Hỗ trợ cả Hủy mềm (status = 'CANCELLED' + hủy nhắc nhở PENDING) và Xóa cứng (DELETE)
 * - Tự động đồng bộ lại remind_at của nhắc nhở khi dời start_time
 * - Hỗ trợ truy vấn Lịch tổng hợp (cá nhân + mọi nhóm), lọc riêng và đồng bộ delta theo updated_at.
 */
public class EventDao {

    private static final String SELECT_JOINED_FOR_VIEWER = """
            SELECT e.*,
                   g.name        AS group_name,
                   u.username    AS creator_username,
                   u.full_name   AS creator_full_name,
                   ep.rsvp_status AS current_user_rsvp,
                   t_link.id     AS linked_task_id,
                   t_link.title  AS linked_task_title,
                   t_link.status AS linked_task_status
            FROM events e
            JOIN users u ON u.id = e.created_by
            LEFT JOIN groups g ON g.id = e.group_id
            LEFT JOIN event_participants ep ON ep.event_id = e.id AND ep.user_id = ?
            LEFT JOIN tasks t_link ON t_link.scheduled_event_id = e.id
            """;

    private final DatabaseManager db;
    private final EventReminderDao reminderDao;

    public EventDao() {
        this(DatabaseManager.getInstance());
    }

    public EventDao(DatabaseManager db) {
        this.db = db;
        this.reminderDao = new EventReminderDao(db);
    }

    public Event insert(Event event) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return insert(conn, event);
        }
    }

    public Event insert(Connection conn, Event event) throws SQLException {
        String sql = """
                INSERT INTO events (
                    group_id, created_by, title, description, location, meeting_url, color, start_time, end_time, status,
                    recurrence_rule, recurrence_until, recurrence_timezone, parent_event_id, recurrence_instance_start
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """;
        long newId;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, event.getGroupId());
            ps.setLong(2, event.getCreatedBy());
            ps.setString(3, event.getTitle());
            ps.setString(4, event.getDescription());
            ps.setString(5, event.getLocation());
            ps.setString(6, event.getMeetingUrl());
            ps.setString(7, event.getColor() != null ? event.getColor() : "#3B82F6");
            JdbcUtil.setOffsetDateTime(ps, 8, event.getStartTime());
            JdbcUtil.setOffsetDateTime(ps, 9, event.getEndTime());
            ps.setString(10, (event.getStatus() != null ? event.getStatus() : EventStatus.SCHEDULED).name());
            ps.setString(11, event.getRecurrenceRule());
            JdbcUtil.setOffsetDateTime(ps, 12, event.getRecurrenceUntil());
            ps.setString(13, event.getRecurrenceTimezone());
            JdbcUtil.setNullableLong(ps, 14, event.getParentEventId());
            JdbcUtil.setOffsetDateTime(ps, 15, event.getRecurrenceInstanceStart());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                newId = rs.getLong("id");
            }
        }
        return findById(conn, newId, event.getCreatedBy()).orElseThrow();
    }

    public Optional<Event> findById(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findById(conn, eventId, null);
        }
    }

    public Optional<Event> findById(Long eventId, Long viewerUserId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findById(conn, eventId, viewerUserId);
        }
    }

    public Optional<Event> findById(Connection conn, Long eventId, Long viewerUserId) throws SQLException {
        String sql = SELECT_JOINED_FOR_VIEWER + " WHERE e.id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, viewerUserId);
            ps.setLong(2, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedRow(rs)) : Optional.empty();
            }
        }
    }

    /**
     * Cập nhật sự kiện với Optimistic Locking (kiểm tra expectedVersion == event.getVersion()).
     * Nếu thời gian start_time thay đổi, tự động tính lại remind_at (và mở lại PENDING cho mốc tương lai) trong cùng Transaction.
     */
    public Optional<Event> update(Event event) throws SQLException {
        return db.inTransaction(conn -> update(conn, event));
    }

    public Optional<Event> update(Connection conn, Event event) throws SQLException {
        if (event.getId() == null || event.getVersion() == null) {
            throw new IllegalArgumentException("Cần cung cấp id và version hiện tại của Event để kiểm tra Optimistic Locking");
        }

        OffsetDateTime previousStartTime = null;
        try (PreparedStatement ps = conn.prepareStatement("SELECT start_time, version FROM events WHERE id = ?")) {
            ps.setLong(1, event.getId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                previousStartTime = JdbcUtil.getOffsetDateTime(rs, "start_time");
            }
        }

        String updateSql = """
                UPDATE events
                SET title = ?,
                    description = ?,
                    location = ?,
                    meeting_url = ?,
                    color = ?,
                    start_time = ?,
                    end_time = ?,
                    status = ?,
                    recurrence_rule = ?,
                    recurrence_until = ?,
                    recurrence_timezone = ?
                WHERE id = ? AND version = ?
                RETURNING id
                """;
        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
            ps.setString(1, event.getTitle());
            ps.setString(2, event.getDescription());
            ps.setString(3, event.getLocation());
            ps.setString(4, event.getMeetingUrl());
            ps.setString(5, event.getColor() != null ? event.getColor() : "#3B82F6");
            JdbcUtil.setOffsetDateTime(ps, 6, event.getStartTime());
            JdbcUtil.setOffsetDateTime(ps, 7, event.getEndTime());
            ps.setString(8, (event.getStatus() != null ? event.getStatus() : EventStatus.SCHEDULED).name());
            ps.setString(9, event.getRecurrenceRule());
            JdbcUtil.setOffsetDateTime(ps, 10, event.getRecurrenceUntil());
            ps.setString(11, event.getRecurrenceTimezone());
            ps.setLong(12, event.getId());
            ps.setLong(13, event.getVersion());

            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throwIfVersionConflict(conn, event.getId(), event.getVersion());
                    return Optional.empty();
                }
            }
        }

        // Nếu sự kiện thường (không lặp) bị đổi start_time -> tính lại remind_at cho các mốc nhắc nhở
        if (event.getRecurrenceRule() == null
                && (previousStartTime == null || !previousStartTime.isEqual(event.getStartTime()))) {
            reminderDao.rescheduleForNewStartTime(conn, event.getId(), event.getStartTime());
        }

        return findById(conn, event.getId(), event.getCreatedBy());
    }

    /**
     * Hủy mềm sự kiện (Soft-cancel): chuyển status = 'CANCELLED' (tăng version phục vụ đồng bộ delta)
     * và tự động hủy mọi nhắc nhở PENDING của sự kiện trong cùng một Transaction.
     */
    public Optional<Event> cancelEvent(Long eventId, long expectedVersion) throws SQLException {
        return db.inTransaction(conn -> cancelEvent(conn, eventId, expectedVersion));
    }

    public Optional<Event> cancelEvent(Connection conn, Long eventId, long expectedVersion) throws SQLException {
        String sql = """
                UPDATE events
                SET status = 'CANCELLED'
                WHERE id = ? AND version = ?
                RETURNING id
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, expectedVersion);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throwIfVersionConflict(conn, eventId, expectedVersion);
                    return Optional.empty();
                }
            }
        }
        reminderDao.cancelPendingByEventId(conn, eventId);
        return findById(conn, eventId, null);
    }

    /**
     * Xóa cứng sự kiện khỏi CSDL (Hard-delete, tự động CASCADE sang event_participants và event_reminders).
     */
    public boolean hardDelete(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return hardDelete(conn, eventId);
        }
    }

    public boolean hardDelete(Connection conn, Long eventId) throws SQLException {
        String sql = "DELETE FROM events WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * Truy vấn hợp nhất "Lịch tổng hợp của tôi" trong khoảng [rangeStart, rangeEnd):
     * gộp cả lịch cá nhân của user lẫn mọi lịch nhóm mà user là thành viên chính thức.
     */
    public List<Event> findUnifiedCalendarForUser(
            Long userId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findUnifiedCalendarForUser(conn, userId, rangeStart, rangeEnd, includeCancelled);
        }
    }

    public List<Event> findUnifiedCalendarForUser(
            Connection conn,
            Long userId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT_JOINED_FOR_VIEWER)
                .append("""
                         WHERE (
                             (e.group_id IS NULL AND e.created_by = ?)
                             OR (e.group_id IS NOT NULL AND EXISTS (
                                 SELECT 1 FROM group_members gm
                                 WHERE gm.group_id = e.group_id AND gm.user_id = ?
                             ))
                         )
                           AND (
                               (e.recurrence_rule IS NULL AND e.start_time < ? AND e.end_time > ?)
                               OR (e.recurrence_rule IS NOT NULL AND e.parent_event_id IS NULL
                                   AND e.start_time < ?
                                   AND (e.recurrence_until IS NULL OR e.recurrence_until >= ?))
                           )
                        """);
        if (!includeCancelled) {
            sql.append(" AND e.status <> 'CANCELLED'");
        }
        sql.append(" ORDER BY e.start_time ASC, e.id ASC");

        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            ps.setLong(3, userId);
            JdbcUtil.setOffsetDateTime(ps, 4, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 5, rangeStart);
            JdbcUtil.setOffsetDateTime(ps, 6, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 7, rangeStart);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    public List<Event> findPersonalEvents(
            Long userId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findPersonalEvents(conn, userId, rangeStart, rangeEnd, includeCancelled);
        }
    }

    public List<Event> findPersonalEvents(
            Connection conn,
            Long userId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT_JOINED_FOR_VIEWER)
                .append("""
                         WHERE e.group_id IS NULL AND e.created_by = ?
                           AND (
                               (e.recurrence_rule IS NULL AND e.start_time < ? AND e.end_time > ?)
                               OR (e.recurrence_rule IS NOT NULL AND e.parent_event_id IS NULL
                                   AND e.start_time < ?
                                   AND (e.recurrence_until IS NULL OR e.recurrence_until >= ?))
                           )
                        """);
        if (!includeCancelled) {
            sql.append(" AND e.status <> 'CANCELLED'");
        }
        sql.append(" ORDER BY e.start_time ASC, e.id ASC");

        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            JdbcUtil.setOffsetDateTime(ps, 3, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 4, rangeStart);
            JdbcUtil.setOffsetDateTime(ps, 5, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 6, rangeStart);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    public List<Event> findGroupEvents(
            Long groupId,
            Long viewerUserId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findGroupEvents(conn, groupId, viewerUserId, rangeStart, rangeEnd, includeCancelled);
        }
    }

    public List<Event> findGroupEvents(
            Connection conn,
            Long groupId,
            Long viewerUserId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT_JOINED_FOR_VIEWER)
                .append("""
                         WHERE e.group_id = ?
                           AND (
                               (e.recurrence_rule IS NULL AND e.start_time < ? AND e.end_time > ?)
                               OR (e.recurrence_rule IS NOT NULL AND e.parent_event_id IS NULL
                                   AND e.start_time < ?
                                   AND (e.recurrence_until IS NULL OR e.recurrence_until >= ?))
                           )
                        """);
        if (!includeCancelled) {
            sql.append(" AND e.status <> 'CANCELLED'");
        }
        sql.append(" ORDER BY e.start_time ASC, e.id ASC");

        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            JdbcUtil.setNullableLong(ps, 1, viewerUserId);
            ps.setLong(2, groupId);
            JdbcUtil.setOffsetDateTime(ps, 3, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 4, rangeStart);
            JdbcUtil.setOffsetDateTime(ps, 5, rangeEnd);
            JdbcUtil.setOffsetDateTime(ps, 6, rangeStart);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    /**
     * Tìm kiếm toàn cục sự kiện user có quyền xem theo tiêu đề, địa điểm hoặc mô tả
     * (thoát ký tự đại diện '\', '%', '_' để khớp chính xác), lọc theo nhóm / RSVP / trạng thái hủy.
     */
    public List<Event> searchVisibleEvents(
            Long userId,
            String keyword,
            Long groupId,
            RsvpStatus rsvpStatus,
            boolean includeCancelled,
            int limit) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return searchVisibleEvents(conn, userId, keyword, groupId, rsvpStatus, includeCancelled, limit);
        }
    }

    public List<Event> searchVisibleEvents(
            Connection conn,
            Long userId,
            String keyword,
            Long groupId,
            RsvpStatus rsvpStatus,
            boolean includeCancelled,
            int limit) throws SQLException {
        int clampedLimit = Math.max(1, Math.min(limit, 100));
        StringBuilder sql = new StringBuilder(SELECT_JOINED_FOR_VIEWER)
                .append("""
                         WHERE (
                             (e.group_id IS NULL AND e.created_by = ?)
                             OR (e.group_id IS NOT NULL AND EXISTS (
                                 SELECT 1 FROM group_members gm
                                 WHERE gm.group_id = e.group_id AND gm.user_id = ?
                             ))
                         )
                        """);

        List<Object> params = new ArrayList<>();
        params.add(userId);
        params.add(userId);
        params.add(userId);

        if (groupId != null) {
            sql.append(" AND e.group_id = ?");
            params.add(groupId);
        }
        if (rsvpStatus != null) {
            sql.append(" AND ep.rsvp_status = ?");
            params.add(rsvpStatus.name());
        }
        if (!includeCancelled) {
            sql.append(" AND e.status <> 'CANCELLED'");
        }
        if (keyword != null && !keyword.isBlank()) {
            String escaped = escapeLikePattern(keyword.trim());
            String pattern = "%" + escaped + "%";
            sql.append("""
                     AND (
                         e.title ILIKE ? ESCAPE '\\'
                         OR COALESCE(e.location, '') ILIKE ? ESCAPE '\\'
                         OR COALESCE(e.description, '') ILIKE ? ESCAPE '\\'
                     )
                    """);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }

        sql.append(" ORDER BY e.start_time DESC, e.id DESC LIMIT ?");
        params.add(clampedLimit);

        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object val = params.get(i);
                int idx = i + 1;
                if (val instanceof Long l) {
                    ps.setLong(idx, l);
                } else if (val instanceof Integer n) {
                    ps.setInt(idx, n);
                } else {
                    ps.setString(idx, val.toString());
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    private static String escapeLikePattern(String raw) {
        return raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /**
     * Phục vụ tối ưu đồng bộ trạng thái lịch (Delta Sync):
     * Lấy mọi sự kiện user có quyền thấy đã thay đổi sau mốc thời gian since (bao gồm cả CANCELLED).
     */
    public List<Event> findVisibleUpdatedSince(Long userId, OffsetDateTime since) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findVisibleUpdatedSince(conn, userId, since);
        }
    }

    public List<Event> findVisibleUpdatedSince(Connection conn, Long userId, OffsetDateTime since) throws SQLException {
        String sql = SELECT_JOINED_FOR_VIEWER + """
                 WHERE (
                     (e.group_id IS NULL AND e.created_by = ?)
                     OR (e.group_id IS NOT NULL AND EXISTS (
                         SELECT 1 FROM group_members gm
                         WHERE gm.group_id = e.group_id AND gm.user_id = ?
                     ))
                 )
                   AND e.updated_at > ?
                 ORDER BY e.updated_at ASC, e.id ASC
                """;
        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            ps.setLong(3, userId);
            JdbcUtil.setOffsetDateTime(ps, 4, since);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    public List<Event> findExceptionsForMastersInWindow(
            Connection conn,
            List<Long> masterIds,
            Long viewerUserId,
            OffsetDateTime windowStart,
            OffsetDateTime windowEnd) throws SQLException {
        if (masterIds == null || masterIds.isEmpty()) {
            return List.of();
        }
        Array idArray = conn.createArrayOf("bigint", masterIds.toArray(Long[]::new));
        String sql = SELECT_JOINED_FOR_VIEWER + """
                 WHERE e.parent_event_id = ANY (?)
                   AND e.recurrence_instance_start >= ?
                   AND e.recurrence_instance_start < ?
                 ORDER BY e.recurrence_instance_start ASC, e.id ASC
                """;
        List<Event> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, viewerUserId);
            ps.setArray(2, idArray);
            JdbcUtil.setOffsetDateTime(ps, 3, windowStart);
            JdbcUtil.setOffsetDateTime(ps, 4, windowEnd);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        } finally {
            idArray.free();
        }
        return list;
    }

    public Optional<Event> findExceptionByMasterAndInstance(
            Connection conn,
            Long masterId,
            OffsetDateTime instanceStart,
            Long viewerUserId) throws SQLException {
        String sql = SELECT_JOINED_FOR_VIEWER + """
                 WHERE e.parent_event_id = ?
                   AND e.recurrence_instance_start = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, viewerUserId);
            ps.setLong(2, masterId);
            JdbcUtil.setOffsetDateTime(ps, 3, instanceStart);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedRow(rs)) : Optional.empty();
            }
        }
    }

    public Set<Instant> findExceptionInstanceStartsFrom(
            Connection conn,
            Long masterId,
            OffsetDateTime fromInclusive) throws SQLException {
        String sql = """
                SELECT recurrence_instance_start
                FROM events
                WHERE parent_event_id = ?
                  AND recurrence_instance_start >= ?
                """;
        Set<Instant> starts = new LinkedHashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, masterId);
            JdbcUtil.setOffsetDateTime(ps, 2, fromInclusive);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    OffsetDateTime dt = JdbcUtil.getOffsetDateTime(rs, "recurrence_instance_start");
                    if (dt != null) {
                        starts.add(dt.toInstant());
                    }
                }
            }
        }
        return starts;
    }

    public Optional<Event> updateRecurrenceBounds(
            Connection conn,
            Long eventId,
            long expectedVersion,
            String newRule,
            OffsetDateTime newUntil) throws SQLException {
        String sql = """
                UPDATE events
                SET recurrence_rule = ?,
                    recurrence_until = ?
                WHERE id = ? AND version = ?
                RETURNING id
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newRule);
            JdbcUtil.setOffsetDateTime(ps, 2, newUntil);
            ps.setLong(3, eventId);
            ps.setLong(4, expectedVersion);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throwIfVersionConflict(conn, eventId, expectedVersion);
                    return Optional.empty();
                }
            }
        }
        return findById(conn, eventId, null);
    }

    public int cancelChildExceptions(Connection conn, Long masterId) throws SQLException {
        String sql = """
                UPDATE events
                SET status = 'CANCELLED'
                WHERE parent_event_id = ? AND status <> 'CANCELLED'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, masterId);
            int count = ps.executeUpdate();
            try (PreparedStatement remPs = conn.prepareStatement("""
                    UPDATE event_reminders r
                    SET status = 'CANCELLED'
                    FROM events e
                    WHERE r.event_id = e.id AND e.parent_event_id = ? AND r.status = 'PENDING'
                    """)) {
                remPs.setLong(1, masterId);
                remPs.executeUpdate();
            }
            return count;
        }
    }

    public int cancelChildExceptionsFrom(Connection conn, Long masterId, OffsetDateTime fromInclusive) throws SQLException {
        String sql = """
                UPDATE events
                SET status = 'CANCELLED'
                WHERE parent_event_id = ? AND recurrence_instance_start >= ? AND status <> 'CANCELLED'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, masterId);
            JdbcUtil.setOffsetDateTime(ps, 2, fromInclusive);
            int count = ps.executeUpdate();
            try (PreparedStatement remPs = conn.prepareStatement("""
                    UPDATE event_reminders r
                    SET status = 'CANCELLED'
                    FROM events e
                    WHERE r.event_id = e.id
                      AND e.parent_event_id = ?
                      AND e.recurrence_instance_start >= ?
                      AND r.status = 'PENDING'
                    """)) {
                remPs.setLong(1, masterId);
                JdbcUtil.setOffsetDateTime(remPs, 2, fromInclusive);
                remPs.executeUpdate();
            }
            return count;
        }
    }

    public int deleteChildExceptionsFrom(Connection conn, Long masterId, OffsetDateTime fromInclusive) throws SQLException {
        String sql = """
                DELETE FROM events
                WHERE parent_event_id = ? AND recurrence_instance_start >= ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, masterId);
            JdbcUtil.setOffsetDateTime(ps, 2, fromInclusive);
            return ps.executeUpdate();
        }
    }

    /**
     * Tự động chuyển các lịch SCHEDULED đã kết thúc (end_time < NOW()) sang COMPLETED
     * và hủy toàn bộ nhắc nhở PENDING còn sót của chúng trong cùng Transaction.
     */
    public List<Event> completeExpiredEvents() throws SQLException {
        return db.inTransaction(this::completeExpiredEvents);
    }

    public List<Event> completeExpiredEvents(Connection conn) throws SQLException {
        List<Long> completedIds = new ArrayList<>();
        String updateSql = """
                UPDATE events
                SET status = 'COMPLETED'
                WHERE status = 'SCHEDULED'
                  AND (
                      (recurrence_rule IS NULL AND end_time < NOW())
                      OR (recurrence_rule IS NOT NULL AND recurrence_until IS NOT NULL AND recurrence_until < NOW())
                  )
                RETURNING id
                """;
        try (PreparedStatement ps = conn.prepareStatement(updateSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                completedIds.add(rs.getLong("id"));
            }
        }
        if (completedIds.isEmpty()) {
            return List.of();
        }

        Array idArray = conn.createArrayOf("bigint", completedIds.toArray(Long[]::new));
        try {
            String cancelRemSql = """
                    UPDATE event_reminders
                    SET status = 'CANCELLED'
                    WHERE event_id = ANY (?) AND status = 'PENDING'
                    """;
            try (PreparedStatement ps = conn.prepareStatement(cancelRemSql)) {
                ps.setArray(1, idArray);
                ps.executeUpdate();
            }

            List<Event> completed = new ArrayList<>(completedIds.size());
            String selectSql = SELECT_JOINED_FOR_VIEWER + " WHERE e.id = ANY (?) ORDER BY e.id ASC";
            try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
                JdbcUtil.setNullableLong(ps, 1, null);
                ps.setArray(2, idArray);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        completed.add(mapJoinedRow(rs));
                    }
                }
            }
            return completed;
        } finally {
            idArray.free();
        }
    }

    private static void throwIfVersionConflict(Connection conn, Long eventId, long expectedVersion) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT version FROM events WHERE id = ?")) {
            ps.setLong(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long actualVersion = rs.getLong("version");
                    throw new OptimisticLockException(eventId, expectedVersion, actualVersion);
                }
            }
        }
    }

    private static Event mapJoinedRow(ResultSet rs) throws SQLException {
        Event e = new Event();
        e.setId(rs.getLong("id"));
        e.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
        e.setCreatedBy(rs.getLong("created_by"));
        e.setTitle(rs.getString("title"));
        e.setDescription(rs.getString("description"));
        e.setLocation(rs.getString("location"));
        e.setMeetingUrl(rs.getString("meeting_url"));
        e.setColor(rs.getString("color"));
        e.setStartTime(JdbcUtil.getOffsetDateTime(rs, "start_time"));
        e.setEndTime(JdbcUtil.getOffsetDateTime(rs, "end_time"));
        e.setStatus(EventStatus.valueOf(rs.getString("status")));
        e.setRecurrenceRule(rs.getString("recurrence_rule"));
        e.setRecurrenceUntil(JdbcUtil.getOffsetDateTime(rs, "recurrence_until"));
        e.setRecurrenceTimezone(rs.getString("recurrence_timezone"));
        e.setParentEventId(JdbcUtil.getNullableLong(rs, "parent_event_id"));
        e.setRecurrenceInstanceStart(JdbcUtil.getOffsetDateTime(rs, "recurrence_instance_start"));
        e.setRecurring(e.getRecurrenceRule() != null || e.getParentEventId() != null);
        e.setSeriesMasterId(e.getParentEventId() != null ? e.getParentEventId() : (e.getRecurrenceRule() != null ? e.getId() : null));
        e.setOccurrenceKey(String.valueOf(e.getId()));
        e.setVersion(rs.getLong("version"));
        e.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        e.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));

        e.setGroupName(rs.getString("group_name"));
        e.setCreatorUsername(rs.getString("creator_username"));
        e.setCreatorFullName(rs.getString("creator_full_name"));
        String rsvpStr = rs.getString("current_user_rsvp");
        if (rsvpStr != null) {
            e.setCurrentUserRsvp(RsvpStatus.valueOf(rsvpStr));
        }
        Long linkedTaskId = JdbcUtil.getNullableLong(rs, "linked_task_id");
        if (linkedTaskId != null) {
            e.setLinkedTaskId(linkedTaskId);
            e.setLinkedTaskTitle(rs.getString("linked_task_title"));
            String linkedStatusStr = rs.getString("linked_task_status");
            if (linkedStatusStr != null) {
                e.setLinkedTaskStatus(TaskStatus.valueOf(linkedStatusStr));
            }
        }
        return e;
    }
}
