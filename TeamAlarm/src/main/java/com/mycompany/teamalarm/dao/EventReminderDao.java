package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * DAO quản lý bảng event_reminders:
 * - Tách riêng mốc nhắc nhở chuẩn 3NF (hỗ trợ đa mốc và đa kênh WEBSOCKET / EMAIL / BOTH)
 * - Tính lại remind_at và tự khôi phục PENDING cho mốc tương lai khi dời lịch
 * - Quét nhắc nhở đến hạn tối ưu qua Partial Index kèm FOR UPDATE SKIP LOCKED chống gửi trùng.
 */
public class EventReminderDao {

    public record ReminderSlot(int remindBeforeMinutes, ReminderChannel channel) {
    }

    public record ScheduledReminderSlot(
            int remindBeforeMinutes,
            ReminderChannel channel,
            OffsetDateTime remindAt,
            ReminderStatus status) {
    }

    private final DatabaseManager db;

    public EventReminderDao() {
        this(DatabaseManager.getInstance());
    }

    public EventReminderDao(DatabaseManager db) {
        this.db = db;
    }

    public EventReminder insert(EventReminder reminder) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return insert(conn, reminder);
        }
    }

    public EventReminder insert(Connection conn, EventReminder reminder) throws SQLException {
        String sql = """
                INSERT INTO event_reminders (event_id, remind_before_minutes, remind_at, channel, status)
                VALUES (?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, reminder.getEventId());
            ps.setInt(2, reminder.getRemindBeforeMinutes());
            JdbcUtil.setOffsetDateTime(ps, 3, reminder.getRemindAt());
            ps.setString(4, (reminder.getChannel() != null ? reminder.getChannel() : ReminderChannel.WEBSOCKET).name());
            ps.setString(5, (reminder.getStatus() != null ? reminder.getStatus() : ReminderStatus.PENDING).name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapBaseRow(rs);
            }
        }
    }

    /**
     * Thay thế toàn bộ cấu hình mốc nhắc nhở của một sự kiện trong cùng một Transaction.
     */
    public List<EventReminder> replaceRemindersForEvent(
            Long eventId,
            OffsetDateTime eventStartTime,
            List<ReminderSlot> slots) throws SQLException {
        return db.inTransaction(conn -> replaceRemindersForEvent(conn, eventId, eventStartTime, slots));
    }

    public List<EventReminder> replaceRemindersForEvent(
            Connection conn,
            Long eventId,
            OffsetDateTime eventStartTime,
            List<ReminderSlot> slots) throws SQLException {
        return replaceRemindersForEvent(conn, eventId, eventStartTime, slots, false);
    }

    public List<EventReminder> replaceRemindersForEvent(
            Connection conn,
            Long eventId,
            OffsetDateTime eventStartTime,
            List<ReminderSlot> slots,
            boolean cancelPastSlots) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM event_reminders WHERE event_id = ?")) {
            ps.setLong(1, eventId);
            ps.executeUpdate();
        }
        List<EventReminder> created = new ArrayList<>();
        if (slots != null) {
            Set<ReminderSlot> uniqueSlots = new LinkedHashSet<>(slots);
            OffsetDateTime now = OffsetDateTime.now();
            for (ReminderSlot slot : uniqueSlots) {
                ReminderChannel channel = slot.channel() != null ? slot.channel() : ReminderChannel.WEBSOCKET;
                OffsetDateTime remindAt = eventStartTime.minusMinutes(slot.remindBeforeMinutes());
                EventReminder r = new EventReminder(eventId, slot.remindBeforeMinutes(), remindAt, channel);
                if (cancelPastSlots && !remindAt.isAfter(now)) {
                    r.setStatus(ReminderStatus.CANCELLED);
                } else {
                    r.setStatus(ReminderStatus.PENDING);
                }
                created.add(insert(conn, r));
            }
        }
        return created;
    }

    /**
     * Thay thế toàn bộ mốc nhắc nhở của sự kiện lặp lại với remind_at đã tính sẵn cho buổi kế tiếp.
     */
    public List<EventReminder> replaceRecurringRemindersForEvent(
            Connection conn,
            Long eventId,
            List<ScheduledReminderSlot> slots) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM event_reminders WHERE event_id = ?")) {
            ps.setLong(1, eventId);
            ps.executeUpdate();
        }
        List<EventReminder> created = new ArrayList<>();
        if (slots != null) {
            Set<ReminderSlot> seen = new LinkedHashSet<>();
            for (ScheduledReminderSlot slot : slots) {
                ReminderChannel channel = slot.channel() != null ? slot.channel() : ReminderChannel.WEBSOCKET;
                ReminderSlot key = new ReminderSlot(slot.remindBeforeMinutes(), channel);
                if (!seen.add(key)) {
                    continue;
                }
                EventReminder r = new EventReminder(eventId, slot.remindBeforeMinutes(), slot.remindAt(), channel);
                r.setStatus(slot.status() != null ? slot.status() : ReminderStatus.PENDING);
                created.add(insert(conn, r));
            }
        }
        return created;
    }

    /**
     * Đẩy mốc nhắc nhở của sự kiện lặp sang buổi lặp kế tiếp (tôn trọng ràng buộc uq_event_reminder_slot).
     */
    public int rescheduleReminderRow(Connection conn, Long reminderId, OffsetDateTime nextRemindAt) throws SQLException {
        String sql = """
                UPDATE event_reminders
                SET remind_at = ?,
                    status = 'PENDING',
                    sent_at = NULL
                WHERE id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setOffsetDateTime(ps, 1, nextRemindAt);
            ps.setLong(2, reminderId);
            return ps.executeUpdate();
        }
    }

    /**
     * Khi sự kiện bị dời start_time:
     * Cập nhật lại remind_at = newStartTime - remind_before_minutes;
     * nếu mốc mới nằm ở tương lai (remind_at > NOW()) thì đặt lại về PENDING và xóa sent_at để nhắc đúng giờ mới;
     * nếu mốc mới <= NOW(): giữ SENT nếu đã gửi, hoặc chuyển PENDING sang CANCELLED để tránh bắn báo thức trễ.
     */
    public int rescheduleForNewStartTime(Long eventId, OffsetDateTime newStartTime) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return rescheduleForNewStartTime(conn, eventId, newStartTime);
        }
    }

    public int rescheduleForNewStartTime(Connection conn, Long eventId, OffsetDateTime newStartTime) throws SQLException {
        String sql = """
                UPDATE event_reminders
                SET remind_at = ? - (remind_before_minutes * INTERVAL '1 minute'),
                    status = CASE
                        WHEN (? - (remind_before_minutes * INTERVAL '1 minute')) > NOW() THEN 'PENDING'
                        WHEN status = 'SENT' THEN 'SENT'
                        ELSE 'CANCELLED'
                    END,
                    sent_at = CASE
                        WHEN (? - (remind_before_minutes * INTERVAL '1 minute')) > NOW() THEN NULL
                        ELSE sent_at
                    END
                WHERE event_id = ?
                  AND status <> 'CANCELLED'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setOffsetDateTime(ps, 1, newStartTime);
            JdbcUtil.setOffsetDateTime(ps, 2, newStartTime);
            JdbcUtil.setOffsetDateTime(ps, 3, newStartTime);
            ps.setLong(4, eventId);
            return ps.executeUpdate();
        }
    }

    public int cancelPendingByEventId(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return cancelPendingByEventId(conn, eventId);
        }
    }

    public int cancelPendingByEventId(Connection conn, Long eventId) throws SQLException {
        String sql = "UPDATE event_reminders SET status = 'CANCELLED' WHERE event_id = ? AND status = 'PENDING'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            return ps.executeUpdate();
        }
    }

    public List<EventReminder> findByEventId(Long eventId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByEventId(conn, eventId);
        }
    }

    public List<EventReminder> findByEventId(Connection conn, Long eventId) throws SQLException {
        String sql = "SELECT * FROM event_reminders WHERE event_id = ? ORDER BY remind_before_minutes DESC";
        List<EventReminder> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapBaseRow(rs));
                }
            }
        }
        return list;
    }

    /**
     * Quét và chiếm quyền xử lý (claim) lô nhắc nhở đã đến hạn (remind_at <= NOW() và status = 'PENDING').
     * Sử dụng Partial Index idx_event_reminders_pending_due + FOR UPDATE SKIP LOCKED để không bao giờ gửi trùng
     * kể cả khi nhiều luồng Scheduler cùng chạy.
     */
    public List<EventReminder> claimDueReminders(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT r.id
                    FROM event_reminders r
                    JOIN events e ON e.id = r.event_id
                    WHERE r.status = 'PENDING'
                      AND r.remind_at <= NOW()
                      AND e.status = 'SCHEDULED'
                    ORDER BY r.remind_at ASC
                    LIMIT ?
                    FOR UPDATE OF r SKIP LOCKED
                ),
                claimed AS (
                    UPDATE event_reminders r
                    SET status = 'SENT',
                        sent_at = NOW()
                    FROM due
                    WHERE r.id = due.id
                    RETURNING r.*
                )
                SELECT c.*,
                       e.title               AS event_title,
                       e.description         AS event_description,
                       e.location            AS event_location,
                       e.meeting_url         AS event_meeting_url,
                       e.start_time          AS event_start_time,
                       e.end_time            AS event_end_time,
                       e.group_id            AS group_id,
                       e.recurrence_rule     AS recurrence_rule,
                       e.recurrence_timezone AS recurrence_timezone,
                       e.recurrence_until    AS recurrence_until,
                       g.name                AS group_name
                FROM claimed c
                JOIN events e ON e.id = c.event_id
                LEFT JOIN groups g ON g.id = e.group_id
                ORDER BY c.remind_at ASC
                """;
        List<EventReminder> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    EventReminder r = mapBaseRow(rs);
                    r.setEventTitle(rs.getString("event_title"));
                    r.setEventDescription(rs.getString("event_description"));
                    r.setEventLocation(rs.getString("event_location"));
                    r.setEventMeetingUrl(rs.getString("event_meeting_url"));
                    OffsetDateTime seriesStart = JdbcUtil.getOffsetDateTime(rs, "event_start_time");
                    OffsetDateTime seriesEnd = JdbcUtil.getOffsetDateTime(rs, "event_end_time");
                    String recurrenceRule = rs.getString("recurrence_rule");
                    r.setRecurrenceRule(recurrenceRule);
                    r.setRecurrenceTimezone(rs.getString("recurrence_timezone"));
                    r.setRecurrenceUntil(JdbcUtil.getOffsetDateTime(rs, "recurrence_until"));
                    r.setSeriesStartTime(seriesStart);
                    r.setSeriesEndTime(seriesEnd);
                    if (recurrenceRule != null && seriesStart != null && seriesEnd != null && r.getRemindAt() != null) {
                        OffsetDateTime occStart = r.getRemindAt().plusMinutes(r.getRemindBeforeMinutes());
                        Duration duration = Duration.between(seriesStart, seriesEnd);
                        if (duration.isNegative()) {
                            duration = Duration.ZERO;
                        }
                        r.setEventStartTime(occStart);
                        r.setEventEndTime(occStart.plus(duration));
                    } else {
                        r.setEventStartTime(seriesStart);
                        r.setEventEndTime(seriesEnd);
                    }
                    r.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
                    r.setGroupName(rs.getString("group_name"));
                    list.add(r);
                }
            }
        }
        return list;
    }

    private static EventReminder mapBaseRow(ResultSet rs) throws SQLException {
        EventReminder r = new EventReminder();
        r.setId(rs.getLong("id"));
        r.setEventId(rs.getLong("event_id"));
        r.setRemindBeforeMinutes(rs.getInt("remind_before_minutes"));
        r.setRemindAt(JdbcUtil.getOffsetDateTime(rs, "remind_at"));
        r.setChannel(ReminderChannel.valueOf(rs.getString("channel")));
        r.setStatus(ReminderStatus.valueOf(rs.getString("status")));
        r.setSentAt(JdbcUtil.getOffsetDateTime(rs, "sent_at"));
        return r;
    }
}
