package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskReminder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * DAO quản lý bảng task_reminders (chuẩn 3NF):
 * - Thay thế / tính lại mốc nhắc theo due_at của Task.
 * - Quét nhắc đến hạn bằng Partial Index + FOR UPDATE SKIP LOCKED.
 */
public class TaskReminderDao {

    public record ReminderSlot(int remindBeforeMinutes, ReminderChannel channel) {
    }

    private final DatabaseManager db;

    public TaskReminderDao() {
        this(DatabaseManager.getInstance());
    }

    public TaskReminderDao(DatabaseManager db) {
        this.db = db;
    }

    public TaskReminder insert(Connection conn, TaskReminder reminder) throws SQLException {
        String sql = """
                INSERT INTO task_reminders (task_id, remind_before_minutes, remind_at, channel, status)
                VALUES (?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, reminder.getTaskId());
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

    public List<TaskReminder> replaceRemindersForTask(
            Connection conn,
            Long taskId,
            OffsetDateTime dueAt,
            List<ReminderSlot> slots) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM task_reminders WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        }
        if (dueAt == null || slots == null || slots.isEmpty()) {
            return List.of();
        }
        List<TaskReminder> created = new ArrayList<>();
        Set<ReminderSlot> uniqueSlots = new LinkedHashSet<>(slots);
        OffsetDateTime now = OffsetDateTime.now();
        for (ReminderSlot slot : uniqueSlots) {
            ReminderChannel ch = slot.channel() != null ? slot.channel() : ReminderChannel.WEBSOCKET;
            OffsetDateTime remindAt = dueAt.minusMinutes(slot.remindBeforeMinutes());
            TaskReminder r = new TaskReminder();
            r.setTaskId(taskId);
            r.setRemindBeforeMinutes(slot.remindBeforeMinutes());
            r.setRemindAt(remindAt);
            r.setChannel(ch);
            r.setStatus(remindAt.isAfter(now) ? ReminderStatus.PENDING : ReminderStatus.CANCELLED);
            created.add(insert(conn, r));
        }
        return created;
    }

    public void recalculateForDueAt(Connection conn, Long taskId, OffsetDateTime newDueAt) throws SQLException {
        if (newDueAt == null) {
            cancelAllPendingForTask(conn, taskId);
            return;
        }
        String sql = """
                UPDATE task_reminders
                SET remind_at = ? - make_interval(mins => remind_before_minutes),
                    status = CASE
                        WHEN (? - make_interval(mins => remind_before_minutes)) > NOW() THEN 'PENDING'
                        ELSE 'CANCELLED'
                    END,
                    sent_at = CASE
                        WHEN (? - make_interval(mins => remind_before_minutes)) > NOW() THEN NULL
                        ELSE sent_at
                    END
                WHERE task_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setOffsetDateTime(ps, 1, newDueAt);
            JdbcUtil.setOffsetDateTime(ps, 2, newDueAt);
            JdbcUtil.setOffsetDateTime(ps, 3, newDueAt);
            ps.setLong(4, taskId);
            ps.executeUpdate();
        }
    }

    public int cancelAllPendingForTask(Connection conn, Long taskId) throws SQLException {
        String sql = """
                UPDATE task_reminders
                SET status = 'CANCELLED'
                WHERE task_id = ? AND status = 'PENDING'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            return ps.executeUpdate();
        }
    }

    public List<TaskReminder> findByTaskId(Connection conn, Long taskId) throws SQLException {
        String sql = """
                SELECT * FROM task_reminders
                WHERE task_id = ?
                ORDER BY remind_before_minutes DESC, channel ASC
                """;
        List<TaskReminder> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapBaseRow(rs));
                }
            }
        }
        return list;
    }

    public List<TaskReminder> claimDueReminders(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT tr.id
                    FROM task_reminders tr
                    JOIN tasks t ON t.id = tr.task_id
                    WHERE tr.status = 'PENDING'
                      AND tr.remind_at <= NOW()
                      AND t.status IN ('TODO', 'IN_PROGRESS')
                    ORDER BY tr.remind_at ASC, tr.id ASC
                    LIMIT ?
                    FOR UPDATE OF tr SKIP LOCKED
                ),
                updated AS (
                    UPDATE task_reminders tr
                    SET status = 'SENT',
                        sent_at = NOW()
                    FROM due
                    WHERE tr.id = due.id
                    RETURNING tr.*
                )
                SELECT u.*,
                       t.title       AS task_title,
                       t.description AS task_description,
                       t.priority    AS task_priority,
                       t.due_at      AS task_due_at,
                       t.group_id    AS group_id,
                       t.created_by  AS created_by,
                       t.assignee_id AS assignee_id,
                       g.name        AS group_name
                FROM updated u
                JOIN tasks t ON t.id = u.task_id
                LEFT JOIN groups g ON g.id = t.group_id
                ORDER BY u.remind_at ASC, u.id ASC
                """;
        List<TaskReminder> claimed = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskReminder r = mapBaseRow(rs);
                    r.setTaskTitle(rs.getString("task_title"));
                    r.setTaskDescription(rs.getString("task_description"));
                    String p = rs.getString("task_priority");
                    if (p != null) {
                        r.setTaskPriority(TaskPriority.valueOf(p));
                    }
                    r.setTaskDueAt(JdbcUtil.getOffsetDateTime(rs, "task_due_at"));
                    r.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
                    r.setGroupName(rs.getString("group_name"));
                    r.setCreatedBy(rs.getLong("created_by"));
                    r.setAssigneeId(JdbcUtil.getNullableLong(rs, "assignee_id"));
                    claimed.add(r);
                }
            }
        }
        return claimed;
    }

    private static TaskReminder mapBaseRow(ResultSet rs) throws SQLException {
        TaskReminder r = new TaskReminder();
        r.setId(rs.getLong("id"));
        r.setTaskId(rs.getLong("task_id"));
        r.setRemindBeforeMinutes(rs.getInt("remind_before_minutes"));
        r.setRemindAt(JdbcUtil.getOffsetDateTime(rs, "remind_at"));
        r.setChannel(ReminderChannel.valueOf(rs.getString("channel")));
        r.setStatus(ReminderStatus.valueOf(rs.getString("status")));
        r.setSentAt(JdbcUtil.getOffsetDateTime(rs, "sent_at"));
        return r;
    }
}
