package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientStateCode;
import com.mycompany.teamalarm.model.TaskAlarmFiring;
import com.mycompany.teamalarm.model.TaskAlarmRecipientState;
import com.mycompany.teamalarm.model.TaskAlarmTriggerKind;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * DAO quản lý bảng task_alarm_firings & task_alarm_recipient_states (chuẩn 3NF, độc lập với Event Alarm).
 */
public class TaskAlarmDao {

    public record ClaimedTaskSnooze(TaskAlarmFiring firing, Long userId, boolean expiredOrInactive) {
    }

    private final DatabaseManager db;

    public TaskAlarmDao() {
        this(DatabaseManager.getInstance());
    }

    public TaskAlarmDao(DatabaseManager db) {
        this.db = db;
    }

    public TaskAlarmFiring insertFiring(Connection conn, TaskAlarmFiring firing) throws SQLException {
        String sql = """
                INSERT INTO task_alarm_firings (
                    task_id, task_reminder_id, trigger_kind, due_at_snapshot, remind_before_minutes, status
                )
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firing.getTaskId());
            JdbcUtil.setNullableLong(ps, 2, firing.getTaskReminderId());
            ps.setString(3, (firing.getTriggerKind() != null ? firing.getTriggerKind() : TaskAlarmTriggerKind.REMINDER).name());
            JdbcUtil.setOffsetDateTime(ps, 4, firing.getDueAtSnapshot());
            ps.setInt(5, firing.getRemindBeforeMinutes());
            ps.setString(6, (firing.getStatus() != null ? firing.getStatus() : AlarmFiringStatus.ACTIVE).name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapBaseFiring(rs);
            }
        }
    }

    public void insertRecipientsBatch(Connection conn, Long firingId, List<Long> userIds) throws SQLException {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO task_alarm_recipient_states (firing_id, user_id, state)
                VALUES (?, ?, 'PENDING')
                ON CONFLICT (firing_id, user_id) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Long uid : userIds) {
                ps.setLong(1, firingId);
                ps.setLong(2, uid);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public Optional<TaskAlarmFiring> findFiringWithTask(Connection conn, Long firingId) throws SQLException {
        String sql = """
                SELECT af.*,
                       t.title       AS task_title,
                       t.description AS task_description,
                       t.priority    AS task_priority,
                       t.status      AS task_status,
                       t.due_at      AS task_due_at,
                       t.group_id    AS group_id,
                       t.created_by  AS created_by,
                       t.assignee_id AS assignee_id,
                       g.name        AS group_name,
                       ua.full_name  AS assignee_full_name
                FROM task_alarm_firings af
                JOIN tasks t ON t.id = af.task_id
                LEFT JOIN groups g ON g.id = t.group_id
                LEFT JOIN users ua ON ua.id = t.assignee_id
                WHERE af.id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedFiring(rs)) : Optional.empty();
            }
        }
    }

    public Optional<TaskAlarmRecipientState> findRecipientStateForUpdate(
            Connection conn, Long firingId, Long userId) throws SQLException {
        String sql = """
                SELECT * FROM task_alarm_recipient_states
                WHERE firing_id = ? AND user_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRecipient(rs)) : Optional.empty();
            }
        }
    }

    public Map<Long, Set<Long>> supersedeActiveFiringsForTask(Connection conn, Long taskId) throws SQLException {
        String selectSql = """
                SELECT af.id AS firing_id, rs.user_id
                FROM task_alarm_firings af
                LEFT JOIN task_alarm_recipient_states rs ON rs.firing_id = af.id
                    AND rs.state IN ('PENDING', 'SNOOZED')
                WHERE af.task_id = ? AND af.status = 'ACTIVE'
                FOR UPDATE OF af
                """;
        Map<Long, Set<Long>> dismissals = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long fid = rs.getLong("firing_id");
                    Set<Long> users = dismissals.computeIfAbsent(fid, k -> new LinkedHashSet<>());
                    Long uid = JdbcUtil.getNullableLong(rs, "user_id");
                    if (uid != null) {
                        users.add(uid);
                    }
                }
            }
        }
        if (dismissals.isEmpty()) {
            return Map.of();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE task_alarm_firings SET status = 'SUPERSEDED' WHERE task_id = ? AND status = 'ACTIVE'")) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE task_alarm_recipient_states rs
                SET state = 'SUPERSEDED', snooze_until = NULL
                WHERE rs.firing_id = ? AND rs.state IN ('PENDING', 'SNOOZED')
                """)) {
            for (Long fid : dismissals.keySet()) {
                ps.setLong(1, fid);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return dismissals;
    }

    public List<Long> supersedeUserActiveAlarmsInGroup(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                UPDATE task_alarm_recipient_states rs
                SET state = 'SUPERSEDED', snooze_until = NULL
                FROM task_alarm_firings af
                JOIN tasks t ON t.id = af.task_id
                WHERE rs.firing_id = af.id
                  AND t.group_id = ?
                  AND rs.user_id = ?
                  AND af.status = 'ACTIVE'
                  AND rs.state IN ('PENDING', 'SNOOZED')
                RETURNING rs.firing_id
                """;
        List<Long> firingIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    firingIds.add(rs.getLong("firing_id"));
                }
            }
        }
        return firingIds;
    }

    public void markAcked(Connection conn, Long firingId, Long userId) throws SQLException {
        String sql = """
                UPDATE task_alarm_recipient_states
                SET state = 'ACKED', acked_at = NOW(), snooze_until = NULL, snooze_minutes = NULL
                WHERE firing_id = ? AND user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public void markSnoozed(Connection conn, Long firingId, Long userId, int minutes, OffsetDateTime snoozeUntil)
            throws SQLException {
        String sql = """
                UPDATE task_alarm_recipient_states
                SET state = 'SNOOZED',
                    snooze_until = ?,
                    snooze_minutes = ?,
                    snooze_count = snooze_count + 1
                WHERE firing_id = ? AND user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setOffsetDateTime(ps, 1, snoozeUntil);
            ps.setInt(2, minutes);
            ps.setLong(3, firingId);
            ps.setLong(4, userId);
            ps.executeUpdate();
        }
    }

    public Optional<OffsetDateTime> findLastPingedAtForTask(Connection conn, Long taskId) throws SQLException {
        String sql = """
                SELECT MAX(rs.last_pinged_at) AS max_pinged_at
                FROM task_alarm_recipient_states rs
                JOIN task_alarm_firings af ON af.id = rs.firing_id
                WHERE af.task_id = ?
                  AND rs.last_pinged_at IS NOT NULL
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.ofNullable(JdbcUtil.getOffsetDateTime(rs, "max_pinged_at"));
                }
                return Optional.empty();
            }
        }
    }

    public void recordPing(Connection conn, Long firingId, List<Long> recipientIds, Long pingedBy) throws SQLException {
        if (recipientIds == null || recipientIds.isEmpty()) {
            return;
        }
        String sql = """
                UPDATE task_alarm_recipient_states
                SET state = 'PENDING',
                    snooze_until = NULL,
                    last_pinged_at = NOW(),
                    last_pinged_by = ?,
                    ping_count = ping_count + 1
                WHERE firing_id = ? AND user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Long uid : recipientIds) {
                ps.setLong(1, pingedBy);
                ps.setLong(2, firingId);
                ps.setLong(3, uid);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public List<ClaimedTaskSnooze> claimDueSnoozes(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT rs.firing_id, rs.user_id
                    FROM task_alarm_recipient_states rs
                    WHERE rs.state = 'SNOOZED'
                      AND rs.snooze_until <= NOW()
                    ORDER BY rs.snooze_until ASC
                    LIMIT ?
                    FOR UPDATE OF rs SKIP LOCKED
                )
                SELECT d.firing_id, d.user_id,
                       af.task_id, af.task_reminder_id, af.trigger_kind,
                       af.due_at_snapshot, af.remind_before_minutes, af.status AS firing_status, af.fired_at,
                       t.title AS task_title, t.description AS task_description,
                       t.priority AS task_priority, t.status AS task_status,
                       t.due_at AS task_due_at, t.group_id, t.created_by, t.assignee_id,
                       g.name AS group_name, ua.full_name AS assignee_full_name
                FROM due d
                JOIN task_alarm_firings af ON af.id = d.firing_id
                JOIN tasks t ON t.id = af.task_id
                LEFT JOIN groups g ON g.id = t.group_id
                LEFT JOIN users ua ON ua.id = t.assignee_id
                """;
        List<ClaimedTaskSnooze> results = new ArrayList<>();
        List<long[]> toRepend = new ArrayList<>();
        List<long[]> toSupersede = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TaskAlarmFiring af = mapJoinedFiring(rs);
                    long uid = rs.getLong("user_id");
                    boolean inactive = af.getStatus() != AlarmFiringStatus.ACTIVE
                            || (af.getTaskStatus() != TaskStatus.TODO && af.getTaskStatus() != TaskStatus.IN_PROGRESS);
                    if (inactive) {
                        toSupersede.add(new long[]{af.getId(), uid});
                    } else {
                        toRepend.add(new long[]{af.getId(), uid});
                    }
                    results.add(new ClaimedTaskSnooze(af, uid, inactive));
                }
            }
        }
        if (!toRepend.isEmpty()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE task_alarm_recipient_states
                    SET state = 'PENDING', snooze_until = NULL
                    WHERE firing_id = ? AND user_id = ?
                    """)) {
                for (long[] pair : toRepend) {
                    ps.setLong(1, pair[0]);
                    ps.setLong(2, pair[1]);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        if (!toSupersede.isEmpty()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE task_alarm_recipient_states
                    SET state = 'SUPERSEDED', snooze_until = NULL
                    WHERE firing_id = ? AND user_id = ?
                    """)) {
                for (long[] pair : toSupersede) {
                    ps.setLong(1, pair[0]);
                    ps.setLong(2, pair[1]);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        return results;
    }

    public List<TaskAlarmFiring> findPendingCatchUpForUser(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT af.*,
                       t.title       AS task_title,
                       t.description AS task_description,
                       t.priority    AS task_priority,
                       t.status      AS task_status,
                       t.due_at      AS task_due_at,
                       t.group_id    AS group_id,
                       t.created_by  AS created_by,
                       t.assignee_id AS assignee_id,
                       g.name        AS group_name,
                       ua.full_name  AS assignee_full_name
                FROM task_alarm_recipient_states rs
                JOIN task_alarm_firings af ON af.id = rs.firing_id
                JOIN tasks t ON t.id = af.task_id
                LEFT JOIN groups g ON g.id = t.group_id
                LEFT JOIN users ua ON ua.id = t.assignee_id
                WHERE rs.user_id = ?
                  AND rs.state = 'PENDING'
                  AND af.status = 'ACTIVE'
                  AND t.status IN ('TODO', 'IN_PROGRESS')
                ORDER BY af.fired_at DESC, af.id DESC
                """;
        List<TaskAlarmFiring> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedFiring(rs));
                }
            }
        }
        return list;
    }

    private static TaskAlarmFiring mapBaseFiring(ResultSet rs) throws SQLException {
        TaskAlarmFiring af = new TaskAlarmFiring();
        af.setId(rs.getLong("id"));
        af.setTaskId(rs.getLong("task_id"));
        af.setTaskReminderId(JdbcUtil.getNullableLong(rs, "task_reminder_id"));
        af.setTriggerKind(TaskAlarmTriggerKind.valueOf(rs.getString("trigger_kind")));
        af.setDueAtSnapshot(JdbcUtil.getOffsetDateTime(rs, "due_at_snapshot"));
        af.setRemindBeforeMinutes(rs.getInt("remind_before_minutes"));
        af.setStatus(AlarmFiringStatus.valueOf(rs.getString("status")));
        af.setFiredAt(JdbcUtil.getOffsetDateTime(rs, "fired_at"));
        return af;
    }

    private static TaskAlarmFiring mapJoinedFiring(ResultSet rs) throws SQLException {
        TaskAlarmFiring af = new TaskAlarmFiring();
        af.setId(findLong(rs, "id", "firing_id"));
        af.setTaskId(rs.getLong("task_id"));
        af.setTaskReminderId(JdbcUtil.getNullableLong(rs, "task_reminder_id"));
        af.setTriggerKind(TaskAlarmTriggerKind.valueOf(rs.getString("trigger_kind")));
        af.setDueAtSnapshot(JdbcUtil.getOffsetDateTime(rs, "due_at_snapshot"));
        af.setRemindBeforeMinutes(rs.getInt("remind_before_minutes"));
        String st = hasColumn(rs, "firing_status") ? rs.getString("firing_status") : rs.getString("status");
        af.setStatus(AlarmFiringStatus.valueOf(st));
        af.setFiredAt(JdbcUtil.getOffsetDateTime(rs, "fired_at"));
        af.setTaskTitle(rs.getString("task_title"));
        af.setTaskDescription(rs.getString("task_description"));
        String p = rs.getString("task_priority");
        if (p != null) {
            af.setTaskPriority(TaskPriority.valueOf(p));
        }
        String ts = rs.getString("task_status");
        if (ts != null) {
            af.setTaskStatus(TaskStatus.valueOf(ts));
        }
        af.setTaskDueAt(JdbcUtil.getOffsetDateTime(rs, "task_due_at"));
        af.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
        af.setGroupName(rs.getString("group_name"));
        af.setCreatedBy(rs.getLong("created_by"));
        af.setAssigneeId(JdbcUtil.getNullableLong(rs, "assignee_id"));
        af.setAssigneeFullName(rs.getString("assignee_full_name"));
        return af;
    }

    private static TaskAlarmRecipientState mapRecipient(ResultSet rs) throws SQLException {
        TaskAlarmRecipientState r = new TaskAlarmRecipientState();
        r.setFiringId(rs.getLong("firing_id"));
        r.setUserId(rs.getLong("user_id"));
        r.setState(AlarmRecipientStateCode.valueOf(rs.getString("state")));
        r.setSnoozeUntil(JdbcUtil.getOffsetDateTime(rs, "snooze_until"));
        Integer sm = rs.getObject("snooze_minutes", Integer.class);
        r.setSnoozeMinutes(sm);
        r.setSnoozeCount(rs.getInt("snooze_count"));
        r.setAckedAt(JdbcUtil.getOffsetDateTime(rs, "acked_at"));
        r.setLastPingedAt(JdbcUtil.getOffsetDateTime(rs, "last_pinged_at"));
        r.setLastPingedBy(JdbcUtil.getNullableLong(rs, "last_pinged_by"));
        r.setPingCount(rs.getInt("ping_count"));
        r.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return r;
    }

    private static boolean hasColumn(ResultSet rs, String col) throws SQLException {
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            if (col.equalsIgnoreCase(meta.getColumnLabel(i))) {
                return true;
            }
        }
        return false;
    }

    private static long findLong(ResultSet rs, String first, String second) throws SQLException {
        return hasColumn(rs, first) ? rs.getLong(first) : rs.getLong(second);
    }
}
