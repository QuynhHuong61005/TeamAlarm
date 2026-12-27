package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskChecklistItem;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * DAO quản lý bảng tasks và task_checklist_items (chuẩn 3NF):
 * - Optimistic Locking (WHERE id = ? AND version = ?) qua trigger trg_tasks_before_update.
 * - Ẩn chi tiết Time-block cá nhân của người khác (hasPrivateTimeblock = true, scheduledEvent = null).
 * - Quét task quá hạn 1 lần bằng Partial Index + FOR UPDATE SKIP LOCKED.
 */
public class TaskDao {

    public record TaskFilter(
            String scope,
            Long groupId,
            Long eventId,
            List<TaskStatus> statuses,
            TaskPriority priority,
            boolean overdueOnly,
            boolean unassignedOnly,
            OffsetDateTime dueFrom,
            OffsetDateTime dueTo,
            String query) {
    }

    public record UnassignedTaskInfo(Long taskId, String title, Long unlinkedPersonalEventId) {
    }

    public record AffectedTaskRef(Long taskId, Long groupId, Long eventId) {
    }

    private static final String SELECT_JOINED = """
            SELECT t.*,
                   g.name             AS group_name,
                   uc.username        AS creator_username,
                   uc.full_name       AS creator_full_name,
                   ua.username        AS assignee_username,
                   ua.full_name       AS assignee_full_name,
                   ua.avatar_url      AS assignee_avatar_url,
                   le.id              AS linked_ev_id,
                   le.title           AS linked_ev_title,
                   le.start_time      AS linked_ev_start,
                   le.end_time        AS linked_ev_end,
                   le.group_id        AS linked_ev_group_id,
                   le.status          AS linked_ev_status,
                   le.created_by      AS linked_ev_created_by,
                   se.id              AS sched_ev_id,
                   se.title           AS sched_ev_title,
                   se.start_time      AS sched_ev_start,
                   se.end_time        AS sched_ev_end,
                   se.group_id        AS sched_ev_group_id,
                   se.status          AS sched_ev_status,
                   se.created_by      AS sched_ev_created_by,
                   COALESCE(cl.total_cnt, 0) AS checklist_total,
                   COALESCE(cl.done_cnt, 0)  AS checklist_completed,
                   (SELECT MAX(rs.last_pinged_at)
                    FROM task_alarm_recipient_states rs
                    JOIN task_alarm_firings af ON af.id = rs.firing_id
                    WHERE af.task_id = t.id) AS last_pinged_at,
                   (SELECT af2.id
                    FROM task_alarm_firings af2
                    WHERE af2.task_id = t.id AND af2.status = 'ACTIVE'
                    ORDER BY af2.fired_at DESC, af2.id DESC
                    LIMIT 1) AS active_alarm_firing_id
            FROM tasks t
            JOIN users uc ON uc.id = t.created_by
            LEFT JOIN users ua ON ua.id = t.assignee_id
            LEFT JOIN groups g ON g.id = t.group_id
            LEFT JOIN events le ON le.id = t.event_id
            LEFT JOIN events se ON se.id = t.scheduled_event_id
            LEFT JOIN LATERAL (
                SELECT COUNT(*)::int AS total_cnt,
                       COUNT(*) FILTER (WHERE is_completed = TRUE)::int AS done_cnt
                FROM task_checklist_items
                WHERE task_id = t.id
            ) cl ON TRUE
            """;

    private final DatabaseManager db;

    public TaskDao() {
        this(DatabaseManager.getInstance());
    }

    public TaskDao(DatabaseManager db) {
        this.db = db;
    }

    public Task insert(Connection conn, Task task) throws SQLException {
        String sql = """
                INSERT INTO tasks (
                    group_id, event_id, scheduled_event_id, created_by, assignee_id,
                    title, description, priority, status, due_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """;
        long newId;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, task.getGroupId());
            JdbcUtil.setNullableLong(ps, 2, task.getEventId());
            JdbcUtil.setNullableLong(ps, 3, task.getScheduledEventId());
            ps.setLong(4, task.getCreatedBy());
            JdbcUtil.setNullableLong(ps, 5, task.getAssigneeId());
            ps.setString(6, task.getTitle());
            ps.setString(7, task.getDescription());
            ps.setString(8, (task.getPriority() != null ? task.getPriority() : TaskPriority.MEDIUM).name());
            ps.setString(9, (task.getStatus() != null ? task.getStatus() : TaskStatus.TODO).name());
            JdbcUtil.setOffsetDateTime(ps, 10, task.getDueAt());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                newId = rs.getLong("id");
            }
        }
        return findById(conn, newId, task.getCreatedBy()).orElseThrow();
    }

    public Optional<Task> findById(Connection conn, Long taskId, Long viewerUserId) throws SQLException {
        String sql = SELECT_JOINED + " WHERE t.id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedRow(rs, viewerUserId)) : Optional.empty();
            }
        }
    }

    public List<Task> findTasksForUser(Connection conn, Long userId, TaskFilter filter) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT_JOINED)
                .append(" WHERE ( (t.group_id IS NULL AND t.created_by = ?) OR t.group_id IN (SELECT group_id FROM group_members WHERE user_id = ?) ) ");
        List<Object> params = new ArrayList<>();
        params.add(userId);
        params.add(userId);

        if (filter != null) {
            if (filter.scope() != null) {
                switch (filter.scope()) {
                    case "PERSONAL" -> sql.append(" AND t.group_id IS NULL ");
                    case "GROUP" -> sql.append(" AND t.group_id IS NOT NULL ");
                    case "ASSIGNED_TO_ME" -> {
                        sql.append(" AND t.assignee_id = ? ");
                        params.add(userId);
                    }
                    case "CREATED_BY_ME" -> {
                        sql.append(" AND t.created_by = ? ");
                        params.add(userId);
                    }
                    default -> {
                    }
                }
            }
            if (filter.groupId() != null) {
                sql.append(" AND t.group_id = ? ");
                params.add(filter.groupId());
            }
            if (filter.eventId() != null) {
                sql.append(" AND t.event_id = ? ");
                params.add(filter.eventId());
            }
            if (filter.statuses() != null && !filter.statuses().isEmpty()) {
                sql.append(" AND t.status = ANY (?) ");
                params.add(filter.statuses().stream().map(Enum::name).toArray(String[]::new));
            }
            if (filter.priority() != null) {
                sql.append(" AND t.priority = ? ");
                params.add(filter.priority().name());
            }
            if (filter.overdueOnly()) {
                sql.append(" AND t.due_at IS NOT NULL AND t.due_at < NOW() AND t.status IN ('TODO', 'IN_PROGRESS') ");
            }
            if (filter.unassignedOnly()) {
                sql.append(" AND t.group_id IS NOT NULL AND t.assignee_id IS NULL AND t.status IN ('TODO', 'IN_PROGRESS') ");
            }
            if (filter.dueFrom() != null) {
                sql.append(" AND t.due_at >= ? ");
                params.add(filter.dueFrom());
            }
            if (filter.dueTo() != null) {
                sql.append(" AND t.due_at <= ? ");
                params.add(filter.dueTo());
            }
            if (filter.query() != null && !filter.query().isBlank()) {
                sql.append(" AND (LOWER(t.title) LIKE ? OR LOWER(COALESCE(t.description, '')) LIKE ?) ");
                String like = "%" + filter.query().trim().toLowerCase() + "%";
                params.add(like);
                params.add(like);
            }
        }

        sql.append("""
                 ORDER BY
                   CASE WHEN t.status IN ('TODO', 'IN_PROGRESS') THEN 0 ELSE 1 END,
                   CASE WHEN t.due_at IS NOT NULL AND t.due_at < NOW() AND t.status IN ('TODO', 'IN_PROGRESS') THEN 0 ELSE 1 END,
                   t.due_at ASC NULLS LAST,
                   CASE t.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,
                   t.id DESC
                """);

        List<Task> list = new ArrayList<>();
        List<Array> arraysToFree = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                int idx = i + 1;
                if (p instanceof Long l) {
                    ps.setLong(idx, l);
                } else if (p instanceof String s) {
                    ps.setString(idx, s);
                } else if (p instanceof OffsetDateTime odt) {
                    JdbcUtil.setOffsetDateTime(ps, idx, odt);
                } else if (p instanceof String[] arr) {
                    Array sqlArr = conn.createArrayOf("varchar", arr);
                    arraysToFree.add(sqlArr);
                    ps.setArray(idx, sqlArr);
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs, userId));
                }
            }
        } finally {
            for (Array a : arraysToFree) {
                try {
                    a.free();
                } catch (SQLException ignore) {
                }
            }
        }
        return list;
    }

    public int countBadgeForUser(Connection conn, Long userId, OffsetDateTime dayEnd) throws SQLException {
        String sql = """
                SELECT COUNT(*)::int
                FROM tasks
                WHERE assignee_id = ?
                  AND status IN ('TODO', 'IN_PROGRESS')
                  AND due_at IS NOT NULL
                  AND due_at <= ?
                  AND (group_id IS NULL OR group_id IN (SELECT group_id FROM group_members WHERE user_id = ?))
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            JdbcUtil.setOffsetDateTime(ps, 2, dayEnd);
            ps.setLong(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public Task updateWithOptimisticLock(
            Connection conn,
            Long taskId,
            long expectedVersion,
            String title,
            String description,
            TaskPriority priority,
            TaskStatus status,
            Long assigneeId,
            OffsetDateTime dueAt,
            OffsetDateTime completedAt,
            Long completedBy,
            OffsetDateTime overdueNotifiedAt,
            Long scheduledEventId,
            Long viewerUserId) throws SQLException {
        String sql = """
                UPDATE tasks
                SET title = ?,
                    description = ?,
                    priority = ?,
                    status = ?,
                    assignee_id = ?,
                    due_at = ?,
                    completed_at = ?,
                    completed_by = ?,
                    overdue_notified_at = ?,
                    scheduled_event_id = ?
                WHERE id = ? AND version = ?
                """;
        int updated;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority.name());
            ps.setString(4, status.name());
            JdbcUtil.setNullableLong(ps, 5, assigneeId);
            JdbcUtil.setOffsetDateTime(ps, 6, dueAt);
            JdbcUtil.setOffsetDateTime(ps, 7, completedAt);
            JdbcUtil.setNullableLong(ps, 8, completedBy);
            JdbcUtil.setOffsetDateTime(ps, 9, overdueNotifiedAt);
            JdbcUtil.setNullableLong(ps, 10, scheduledEventId);
            ps.setLong(11, taskId);
            ps.setLong(12, expectedVersion);
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            throwIfVersionConflict(conn, taskId, expectedVersion);
            return null;
        }
        return findById(conn, taskId, viewerUserId).orElseThrow();
    }

    public Task updateStatusWithOptimisticLock(
            Connection conn,
            Long taskId,
            long expectedVersion,
            TaskStatus status,
            OffsetDateTime completedAt,
            Long completedBy,
            Long viewerUserId) throws SQLException {
        String sql = """
                UPDATE tasks
                SET status = ?,
                    completed_at = ?,
                    completed_by = ?
                WHERE id = ? AND version = ?
                """;
        int updated;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            JdbcUtil.setOffsetDateTime(ps, 2, completedAt);
            JdbcUtil.setNullableLong(ps, 3, completedBy);
            ps.setLong(4, taskId);
            ps.setLong(5, expectedVersion);
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            throwIfVersionConflict(conn, taskId, expectedVersion);
            return null;
        }
        return findById(conn, taskId, viewerUserId).orElseThrow();
    }

    public Task claimWithOptimisticLock(
            Connection conn,
            Long taskId,
            long expectedVersion,
            Long actorId) throws SQLException {
        String sql = """
                UPDATE tasks
                SET assignee_id = ?
                WHERE id = ? AND version = ? AND assignee_id IS NULL
                """;
        int updated;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, actorId);
            ps.setLong(2, taskId);
            ps.setLong(3, expectedVersion);
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            throwIfVersionConflict(conn, taskId, expectedVersion);
            return null;
        }
        return findById(conn, taskId, actorId).orElseThrow();
    }

    public void setScheduledEventId(Connection conn, Long taskId, Long scheduledEventId) throws SQLException {
        String sql = "UPDATE tasks SET scheduled_event_id = ? WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setNullableLong(ps, 1, scheduledEventId);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        }
    }

    public boolean deleteById(Connection conn, Long taskId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM tasks WHERE id = ?")) {
            ps.setLong(1, taskId);
            return ps.executeUpdate() > 0;
        }
    }

    public List<AffectedTaskRef> findTasksReferencingEvent(Connection conn, Long eventId) throws SQLException {
        String sql = """
                SELECT id, group_id, event_id
                FROM tasks
                WHERE event_id = ? OR scheduled_event_id = ?
                """;
        List<AffectedTaskRef> refs = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    refs.add(new AffectedTaskRef(
                            rs.getLong("id"),
                            JdbcUtil.getNullableLong(rs, "group_id"),
                            JdbcUtil.getNullableLong(rs, "event_id")));
                }
            }
        }
        return refs;
    }

    /**
     * Khi thành viên rời nhóm / bị xóa: chuyển mọi task đang mở được giao cho user đó về Chưa phân công
     * và tự tách liên kết nếu task đang trỏ tới Event Time-block CÁ NHÂN của chính user đó.
     */
    public List<UnassignedTaskInfo> unassignUserOpenTasksInGroup(
            Connection conn, Long groupId, Long userId) throws SQLException {
        String selectSql = """
                SELECT t.id, t.title, se.id AS personal_ev_id
                FROM tasks t
                LEFT JOIN events se ON se.id = t.scheduled_event_id
                    AND se.group_id IS NULL
                    AND se.created_by = ?
                WHERE t.group_id = ?
                  AND t.assignee_id = ?
                  AND t.status IN ('TODO', 'IN_PROGRESS')
                FOR UPDATE OF t
                """;
        List<UnassignedTaskInfo> affected = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
            ps.setLong(1, userId);
            ps.setLong(2, groupId);
            ps.setLong(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    affected.add(new UnassignedTaskInfo(
                            rs.getLong("id"),
                            rs.getString("title"),
                            JdbcUtil.getNullableLong(rs, "personal_ev_id")));
                }
            }
        }
        if (affected.isEmpty()) {
            return List.of();
        }
        String updateSql = """
                UPDATE tasks
                SET assignee_id = NULL,
                    scheduled_event_id = CASE
                        WHEN scheduled_event_id = ? THEN NULL
                        ELSE scheduled_event_id
                    END
                WHERE id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
            for (UnassignedTaskInfo info : affected) {
                JdbcUtil.setNullableLong(ps, 1, info.unlinkedPersonalEventId());
                ps.setLong(2, info.taskId());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return affected;
    }

    public List<Task> claimOverdueTasks(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT id
                    FROM tasks
                    WHERE due_at IS NOT NULL
                      AND due_at <= NOW()
                      AND overdue_notified_at IS NULL
                      AND status IN ('TODO', 'IN_PROGRESS')
                    ORDER BY due_at ASC, id ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                ),
                updated AS (
                    UPDATE tasks t
                    SET overdue_notified_at = NOW()
                    FROM due
                    WHERE t.id = due.id
                    RETURNING t.id
                )
                SELECT q.*
                FROM (
                """ + SELECT_JOINED + """
                ) q
                JOIN updated u ON u.id = q.id
                ORDER BY q.due_at ASC, q.id ASC
                """;
        List<Task> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs, null));
                }
            }
        }
        return list;
    }

    public List<TaskChecklistItem> findChecklistByTaskId(Connection conn, Long taskId) throws SQLException {
        String sql = """
                SELECT * FROM task_checklist_items
                WHERE task_id = ?
                ORDER BY sort_order ASC, id ASC
                """;
        List<TaskChecklistItem> items = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    items.add(mapChecklistRow(rs));
                }
            }
        }
        return items;
    }

    public Optional<TaskChecklistItem> findChecklistItem(Connection conn, Long taskId, Long itemId) throws SQLException {
        String sql = "SELECT * FROM task_checklist_items WHERE id = ? AND task_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, itemId);
            ps.setLong(2, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapChecklistRow(rs)) : Optional.empty();
            }
        }
    }

    public TaskChecklistItem insertChecklistItem(Connection conn, Long taskId, String title, int sortOrder) throws SQLException {
        String sql = """
                INSERT INTO task_checklist_items (task_id, title, is_completed, sort_order)
                VALUES (?, ?, FALSE, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setString(2, title);
            ps.setInt(3, sortOrder);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapChecklistRow(rs);
            }
        }
    }

    public int nextChecklistSortOrder(Connection conn, Long taskId) throws SQLException {
        String sql = "SELECT COALESCE(MAX(sort_order) + 1, 0) FROM task_checklist_items WHERE task_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public TaskChecklistItem updateChecklistItem(
            Connection conn,
            Long itemId,
            String title,
            boolean completed,
            int sortOrder,
            Long completedBy,
            OffsetDateTime completedAt) throws SQLException {
        String sql = """
                UPDATE task_checklist_items
                SET title = ?,
                    is_completed = ?,
                    sort_order = ?,
                    completed_by = ?,
                    completed_at = ?
                WHERE id = ?
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setBoolean(2, completed);
            ps.setInt(3, sortOrder);
            JdbcUtil.setNullableLong(ps, 4, completedBy);
            JdbcUtil.setOffsetDateTime(ps, 5, completedAt);
            ps.setLong(6, itemId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapChecklistRow(rs);
            }
        }
    }

    public boolean deleteChecklistItem(Connection conn, Long taskId, Long itemId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM task_checklist_items WHERE id = ? AND task_id = ?")) {
            ps.setLong(1, itemId);
            ps.setLong(2, taskId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean areAllChecklistItemsCompleted(Connection conn, Long taskId) throws SQLException {
        String sql = """
                SELECT COUNT(*)::int AS total_cnt,
                       COUNT(*) FILTER (WHERE is_completed = TRUE)::int AS done_cnt
                FROM task_checklist_items
                WHERE task_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int total = rs.getInt("total_cnt");
                    int done = rs.getInt("done_cnt");
                    return total > 0 && done == total;
                }
                return false;
            }
        }
    }

    private static void throwIfVersionConflict(Connection conn, Long taskId, long expectedVersion) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT version FROM tasks WHERE id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new OptimisticLockException(taskId, expectedVersion, rs.getLong("version"));
                }
            }
        }
    }

    private static Task mapJoinedRow(ResultSet rs, Long viewerUserId) throws SQLException {
        Task t = new Task();
        t.setId(rs.getLong("id"));
        t.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
        t.setEventId(JdbcUtil.getNullableLong(rs, "event_id"));
        t.setScheduledEventId(JdbcUtil.getNullableLong(rs, "scheduled_event_id"));
        t.setCreatedBy(rs.getLong("created_by"));
        t.setAssigneeId(JdbcUtil.getNullableLong(rs, "assignee_id"));
        t.setTitle(rs.getString("title"));
        t.setDescription(rs.getString("description"));
        t.setPriority(TaskPriority.valueOf(rs.getString("priority")));
        t.setStatus(TaskStatus.valueOf(rs.getString("status")));
        t.setDueAt(JdbcUtil.getOffsetDateTime(rs, "due_at"));
        t.setCompletedAt(JdbcUtil.getOffsetDateTime(rs, "completed_at"));
        t.setCompletedBy(JdbcUtil.getNullableLong(rs, "completed_by"));
        t.setOverdueNotifiedAt(JdbcUtil.getOffsetDateTime(rs, "overdue_notified_at"));
        t.setVersion(rs.getLong("version"));
        t.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        t.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));

        t.setGroupName(rs.getString("group_name"));
        t.setCreatorUsername(rs.getString("creator_username"));
        t.setCreatorFullName(rs.getString("creator_full_name"));
        t.setAssigneeUsername(rs.getString("assignee_username"));
        t.setAssigneeFullName(rs.getString("assignee_full_name"));
        t.setAssigneeAvatarUrl(rs.getString("assignee_avatar_url"));
        t.setChecklistTotal(rs.getInt("checklist_total"));
        t.setChecklistCompleted(rs.getInt("checklist_completed"));
        t.setLastPingedAt(JdbcUtil.getOffsetDateTime(rs, "last_pinged_at"));
        t.setActiveAlarmFiringId(JdbcUtil.getNullableLong(rs, "active_alarm_firing_id"));

        boolean open = t.getStatus() == TaskStatus.TODO || t.getStatus() == TaskStatus.IN_PROGRESS;
        t.setOverdue(open && t.getDueAt() != null && t.getDueAt().isBefore(OffsetDateTime.now()));

        Long linkedEvId = JdbcUtil.getNullableLong(rs, "linked_ev_id");
        if (linkedEvId != null) {
            t.setLinkedEvent(new Task.LinkedEventSummary(
                    linkedEvId,
                    rs.getString("linked_ev_title"),
                    JdbcUtil.getOffsetDateTime(rs, "linked_ev_start"),
                    JdbcUtil.getOffsetDateTime(rs, "linked_ev_end"),
                    JdbcUtil.getNullableLong(rs, "linked_ev_group_id"),
                    EventStatus.valueOf(rs.getString("linked_ev_status")),
                    rs.getLong("linked_ev_created_by")));
        }

        Long schedEvId = JdbcUtil.getNullableLong(rs, "sched_ev_id");
        if (schedEvId != null) {
            Long schedGroupId = JdbcUtil.getNullableLong(rs, "sched_ev_group_id");
            Long schedOwner = rs.getLong("sched_ev_created_by");
            boolean isPrivateOther = schedGroupId == null && (viewerUserId == null || !schedOwner.equals(viewerUserId));
            if (isPrivateOther) {
                t.setHasPrivateTimeblock(true);
                t.setScheduledEvent(null);
            } else {
                t.setHasPrivateTimeblock(false);
                t.setScheduledEvent(new Task.LinkedEventSummary(
                        schedEvId,
                        rs.getString("sched_ev_title"),
                        JdbcUtil.getOffsetDateTime(rs, "sched_ev_start"),
                        JdbcUtil.getOffsetDateTime(rs, "sched_ev_end"),
                        schedGroupId,
                        EventStatus.valueOf(rs.getString("sched_ev_status")),
                        schedOwner));
            }
        }
        return t;
    }

    private static TaskChecklistItem mapChecklistRow(ResultSet rs) throws SQLException {
        TaskChecklistItem item = new TaskChecklistItem();
        item.setId(rs.getLong("id"));
        item.setTaskId(rs.getLong("task_id"));
        item.setTitle(rs.getString("title"));
        item.setCompleted(rs.getBoolean("is_completed"));
        item.setSortOrder(rs.getInt("sort_order"));
        item.setCompletedBy(JdbcUtil.getNullableLong(rs, "completed_by"));
        item.setCompletedAt(JdbcUtil.getOffsetDateTime(rs, "completed_at"));
        item.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        item.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return item;
    }

    public static Set<Long> collectIds(List<Task> tasks) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Task t : tasks) {
            ids.add(t.getId());
        }
        return ids;
    }
}
