package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.AlarmRecipientStateCode;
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
 * DAO quản lý bảng alarm_firings & alarm_recipient_states (chuẩn 3NF):
 * - Tạo phiên nổ chuông theo từng (event_id, occurrence_start) để cách ly sự kiện lặp.
 * - Supersede phiên chuông cũ khi mốc nhắc mới của cùng buổi nổ hoặc khi lịch bị hủy/dời/auto-complete.
 * - Quét snooze đến hạn qua Partial Index + FOR UPDATE SKIP LOCKED.
 * - Truy vấn điểm danh & phục hồi báo thức bù khi client vừa online lại (AUTH_RESUME).
 */
public class AlarmFiringDao {

    public record ClaimedSnooze(AlarmFiring firing, Long userId, boolean expiredOrInactive) {
    }

    private final DatabaseManager db;

    public AlarmFiringDao() {
        this(DatabaseManager.getInstance());
    }

    public AlarmFiringDao(DatabaseManager db) {
        this.db = db;
    }

    public AlarmFiring insertFiring(Connection conn, AlarmFiring firing) throws SQLException {
        String sql = """
                INSERT INTO alarm_firings (event_id, reminder_id, occurrence_start, occurrence_end, remind_before_minutes, status)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firing.getEventId());
            JdbcUtil.setNullableLong(ps, 2, firing.getReminderId());
            JdbcUtil.setOffsetDateTime(ps, 3, firing.getOccurrenceStart());
            JdbcUtil.setOffsetDateTime(ps, 4, firing.getOccurrenceEnd());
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
                INSERT INTO alarm_recipient_states (firing_id, user_id, state)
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

    public Optional<AlarmFiring> findFiringWithEvent(Connection conn, Long firingId) throws SQLException {
        String sql = """
                SELECT af.*,
                       e.title       AS event_title,
                       e.description AS event_description,
                       e.location    AS event_location,
                       e.meeting_url AS event_meeting_url,
                       e.group_id    AS group_id,
                       e.created_by  AS event_created_by,
                       g.name        AS group_name
                FROM alarm_firings af
                JOIN events e ON e.id = af.event_id
                LEFT JOIN groups g ON g.id = e.group_id
                WHERE af.id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedFiring(rs)) : Optional.empty();
            }
        }
    }

    public Optional<AlarmFiring> findLatestFiringForEvent(
            Connection conn, Long eventId, OffsetDateTime occurrenceStart) throws SQLException {
        String sql = (occurrenceStart != null)
                ? """
                  SELECT af.*,
                         e.title       AS event_title,
                         e.description AS event_description,
                         e.location    AS event_location,
                         e.meeting_url AS event_meeting_url,
                         e.group_id    AS group_id,
                         e.created_by  AS event_created_by,
                         g.name        AS group_name
                  FROM alarm_firings af
                  JOIN events e ON e.id = af.event_id
                  LEFT JOIN groups g ON g.id = e.group_id
                  WHERE af.event_id = ?
                    AND af.occurrence_start = ?
                  ORDER BY af.fired_at DESC, af.id DESC
                  LIMIT 1
                  """
                : """
                  SELECT af.*,
                         e.title       AS event_title,
                         e.description AS event_description,
                         e.location    AS event_location,
                         e.meeting_url AS event_meeting_url,
                         e.group_id    AS group_id,
                         e.created_by  AS event_created_by,
                         g.name        AS group_name
                  FROM alarm_firings af
                  JOIN events e ON e.id = af.event_id
                  LEFT JOIN groups g ON g.id = e.group_id
                  WHERE af.event_id = ?
                  ORDER BY af.fired_at DESC, af.id DESC
                  LIMIT 1
                  """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            if (occurrenceStart != null) {
                JdbcUtil.setOffsetDateTime(ps, 2, occurrenceStart);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedFiring(rs)) : Optional.empty();
            }
        }
    }

    public List<AlarmRecipientState> findRosterByFiringId(Connection conn, Long firingId) throws SQLException {
        String sql = """
                SELECT ars.*, u.username, u.full_name, u.avatar_url
                FROM alarm_recipient_states ars
                JOIN users u ON u.id = ars.user_id
                WHERE ars.firing_id = ?
                ORDER BY CASE ars.state
                    WHEN 'PENDING'    THEN 1
                    WHEN 'SNOOZED'    THEN 2
                    WHEN 'ACKED'      THEN 3
                    WHEN 'SUPERSEDED' THEN 4
                    ELSE 5
                END, u.full_name ASC
                """;
        List<AlarmRecipientState> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRecipient(rs));
                }
            }
        }
        return list;
    }

    /**
     * Tải bảng điểm danh của nhiều firingId trong 1 truy vấn duy nhất (tránh N+1 khi AUTH_RESUME).
     */
    public Map<Long, List<AlarmRecipientState>> findRostersByFiringIds(Connection conn, List<Long> firingIds)
            throws SQLException {
        Map<Long, List<AlarmRecipientState>> byFiring = new LinkedHashMap<>();
        if (firingIds == null || firingIds.isEmpty()) {
            return byFiring;
        }
        String sql = """
                SELECT ars.*, u.username, u.full_name, u.avatar_url
                FROM alarm_recipient_states ars
                JOIN users u ON u.id = ars.user_id
                WHERE ars.firing_id = ANY(?)
                ORDER BY ars.firing_id ASC, CASE ars.state
                    WHEN 'PENDING'    THEN 1
                    WHEN 'SNOOZED'    THEN 2
                    WHEN 'ACKED'      THEN 3
                    WHEN 'SUPERSEDED' THEN 4
                    ELSE 5
                END, u.full_name ASC
                """;
        java.sql.Array arr = conn.createArrayOf("bigint", firingIds.toArray(new Long[0]));
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setArray(1, arr);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    AlarmRecipientState item = mapJoinedRecipient(rs);
                    byFiring.computeIfAbsent(item.getFiringId(), k -> new ArrayList<>()).add(item);
                }
            }
        } finally {
            arr.free();
        }
        return byFiring;
    }

    /**
     * Lấy map (firingId -> Set<userId>) của mọi phiên ACTIVE trong nhóm để phát ALARM_DISMISSED trước khi xóa nhóm.
     */
    public Map<Long, Set<Long>> findActiveDismissalsInGroup(Connection conn, Long groupId) throws SQLException {
        String sql = """
                SELECT ars.firing_id, ars.user_id
                FROM alarm_recipient_states ars
                JOIN alarm_firings af ON af.id = ars.firing_id
                JOIN events e ON e.id = af.event_id
                WHERE e.group_id = ?
                  AND af.status = 'ACTIVE'
                  AND ars.state IN ('PENDING', 'SNOOZED')
                """;
        Map<Long, Set<Long>> map = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.computeIfAbsent(rs.getLong(1), k -> new LinkedHashSet<>()).add(rs.getLong(2));
                }
            }
        }
        return map;
    }

    /**
     * Kiểm tra bằng đồng hồ PostgreSQL xem occurrence_end còn ở tương lai hay không.
     */
    public boolean isFiringOccurrenceStillOpen(Connection conn, Long firingId) throws SQLException {
        String sql = "SELECT (occurrence_end > NOW()) FROM alarm_firings WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    /**
     * Số giây còn lại của cooldown Ping tính bằng đồng hồ PostgreSQL (0 nếu đã hết cooldown).
     */
    public long getPingRetryAfterSeconds(Connection conn, Long firingId, Long targetUserId, long cooldownSeconds)
            throws SQLException {
        String sql = """
                SELECT GREATEST(0, CEIL(? - EXTRACT(EPOCH FROM (NOW() - last_pinged_at))))::bigint
                FROM alarm_recipient_states
                WHERE firing_id = ? AND user_id = ? AND last_pinged_at IS NOT NULL
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, cooldownSeconds);
            ps.setLong(2, firingId);
            ps.setLong(3, targetUserId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Math.max(0L, rs.getLong(1)) : 0L;
            }
        }
    }

    public Optional<AlarmRecipientState> findRecipientStateForUpdate(
            Connection conn, Long firingId, Long userId) throws SQLException {
        String sql = """
                SELECT ars.*, u.username, u.full_name, u.avatar_url
                FROM alarm_recipient_states ars
                JOIN users u ON u.id = ars.user_id
                WHERE ars.firing_id = ? AND ars.user_id = ?
                FOR UPDATE OF ars
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedRecipient(rs)) : Optional.empty();
            }
        }
    }

    public boolean markAcked(Connection conn, Long firingId, Long userId) throws SQLException {
        String sql = """
                UPDATE alarm_recipient_states
                SET state = 'ACKED',
                    acked_at = NOW(),
                    snooze_until = NULL
                WHERE firing_id = ? AND user_id = ?
                  AND state IN ('PENDING', 'SNOOZED')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, firingId);
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean markSnoozed(Connection conn, Long firingId, Long userId, int snoozeMinutes) throws SQLException {
        String sql = """
                UPDATE alarm_recipient_states
                SET state = 'SNOOZED',
                    snooze_minutes = ?,
                    snooze_until = NOW() + (? * INTERVAL '1 minute'),
                    snooze_count = snooze_count + 1
                WHERE firing_id = ? AND user_id = ?
                  AND state IN ('PENDING', 'SNOOZED')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, snoozeMinutes);
            ps.setInt(2, snoozeMinutes);
            ps.setLong(3, firingId);
            ps.setLong(4, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean recordPingAndWake(Connection conn, Long firingId, Long targetUserId, Long actorId) throws SQLException {
        String sql = """
                UPDATE alarm_recipient_states
                SET state = 'PENDING',
                    snooze_until = NULL,
                    last_pinged_at = NOW(),
                    last_pinged_by = ?,
                    ping_count = ping_count + 1
                WHERE firing_id = ? AND user_id = ?
                  AND state IN ('PENDING', 'SNOOZED')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, actorId);
            ps.setLong(2, firingId);
            ps.setLong(3, targetUserId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * Chuyển mọi phiên ACTIVE trước đó của cùng (event_id, occurrence_start) sang SUPERSEDED
     * và trả về map (firingId -> Set<userId>) của các người nhận còn PENDING/SNOOZED để phát ALARM_DISMISSED.
     */
    public Map<Long, Set<Long>> supersedeActiveFiringsForOccurrence(
            Connection conn, Long eventId, OffsetDateTime occurrenceStart) throws SQLException {
        String findSql = """
                SELECT id FROM alarm_firings
                WHERE event_id = ? AND occurrence_start = ? AND status = 'ACTIVE'
                FOR UPDATE
                """;
        List<Long> firingIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(findSql)) {
            ps.setLong(1, eventId);
            JdbcUtil.setOffsetDateTime(ps, 2, occurrenceStart);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    firingIds.add(rs.getLong(1));
                }
            }
        }
        return transitionFirings(conn, firingIds, AlarmFiringStatus.SUPERSEDED);
    }

    /**
     * Chuyển mọi phiên ACTIVE của sự kiện (tùy chọn lọc theo 1 occurrence_start) sang trạng thái kết thúc
     * (CANCELLED / COMPLETED / SUPERSEDED) và trả về map (firingId -> Set<userId>) cần đóng chuông.
     */
    public Map<Long, Set<Long>> closeActiveFiringsForEvent(
            Connection conn, Long eventId, AlarmFiringStatus terminalStatus, OffsetDateTime onlyOccurrenceStart)
            throws SQLException {
        String sql = (onlyOccurrenceStart != null)
                ? "SELECT id FROM alarm_firings WHERE event_id = ? AND occurrence_start = ? AND status = 'ACTIVE' FOR UPDATE"
                : "SELECT id FROM alarm_firings WHERE event_id = ? AND status = 'ACTIVE' FOR UPDATE";
        List<Long> firingIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            if (onlyOccurrenceStart != null) {
                JdbcUtil.setOffsetDateTime(ps, 2, onlyOccurrenceStart);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    firingIds.add(rs.getLong(1));
                }
            }
        }
        return transitionFirings(conn, firingIds, terminalStatus);
    }

    /**
     * Đóng mọi phiên ACTIVE của sự kiện từ mốc occurrence_start >= fromInclusive.
     */
    public Map<Long, Set<Long>> closeActiveFiringsForEventFrom(
            Connection conn, Long eventId, AlarmFiringStatus terminalStatus, OffsetDateTime fromInclusive)
            throws SQLException {
        String sql = """
                SELECT id FROM alarm_firings
                WHERE event_id = ? AND status = 'ACTIVE' AND occurrence_start >= ?
                FOR UPDATE
                """;
        List<Long> firingIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            JdbcUtil.setOffsetDateTime(ps, 2, fromInclusive);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    firingIds.add(rs.getLong(1));
                }
            }
        }
        return transitionFirings(conn, firingIds, terminalStatus);
    }

    /**
     * Đóng mọi phiên ACTIVE trên các bản ghi ngoại lệ (events.parent_event_id = masterId),
     * tùy chọn lọc theo recurrence_instance_start >= fromInclusive.
     */
    public Map<Long, Set<Long>> closeActiveFiringsForChildExceptions(
            Connection conn, Long masterId, AlarmFiringStatus terminalStatus, OffsetDateTime fromInclusive)
            throws SQLException {
        String sql = (fromInclusive != null)
                ? """
                  SELECT af.id FROM alarm_firings af
                  JOIN events e ON e.id = af.event_id
                  WHERE e.parent_event_id = ?
                    AND e.recurrence_instance_start >= ?
                    AND af.status = 'ACTIVE'
                  FOR UPDATE OF af
                  """
                : """
                  SELECT af.id FROM alarm_firings af
                  JOIN events e ON e.id = af.event_id
                  WHERE e.parent_event_id = ?
                    AND af.status = 'ACTIVE'
                  FOR UPDATE OF af
                  """;
        List<Long> firingIds = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, masterId);
            if (fromInclusive != null) {
                JdbcUtil.setOffsetDateTime(ps, 2, fromInclusive);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    firingIds.add(rs.getLong(1));
                }
            }
        }
        return transitionFirings(conn, firingIds, terminalStatus);
    }

    private Map<Long, Set<Long>> transitionFirings(
            Connection conn, List<Long> firingIds, AlarmFiringStatus terminalStatus) throws SQLException {
        Map<Long, Set<Long>> dismissed = new LinkedHashMap<>();
        if (firingIds.isEmpty()) {
            return dismissed;
        }
        for (Long fid : firingIds) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE alarm_firings SET status = ? WHERE id = ?")) {
                ps.setString(1, terminalStatus.name());
                ps.setLong(2, fid);
                ps.executeUpdate();
            }
            String recSql = """
                    UPDATE alarm_recipient_states
                    SET state = 'SUPERSEDED',
                        snooze_until = NULL
                    WHERE firing_id = ?
                      AND state IN ('PENDING', 'SNOOZED')
                    RETURNING user_id
                    """;
            Set<Long> users = new LinkedHashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(recSql)) {
                ps.setLong(1, fid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        users.add(rs.getLong(1));
                    }
                }
            }
            if (!users.isEmpty()) {
                dismissed.put(fid, users);
            }
        }
        return dismissed;
    }

    /**
     * Khi thành viên đổi RSVP sang DECLINED: chuyển PENDING/SNOOZED của người đó trên mọi phiên ACTIVE
     * của sự kiện sang SUPERSEDED và trả về danh sách firingId bị ảnh hưởng.
     */
    public List<Long> supersedeUserActiveAlarmsForEvent(
            Connection conn, Long eventId, Long userId) throws SQLException {
        String sql = """
                UPDATE alarm_recipient_states ars
                SET state = 'SUPERSEDED',
                    snooze_until = NULL
                FROM alarm_firings af
                WHERE ars.firing_id = af.id
                  AND af.event_id = ?
                  AND af.status = 'ACTIVE'
                  AND ars.user_id = ?
                  AND ars.state IN ('PENDING', 'SNOOZED')
                RETURNING ars.firing_id
                """;
        List<Long> affected = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    affected.add(rs.getLong(1));
                }
            }
        }
        return affected;
    }

    /**
     * Khi thành viên rời hoặc bị xóa khỏi nhóm: chuyển PENDING/SNOOZED của người đó
     * trên mọi phiên báo thức ACTIVE thuộc nhóm sang SUPERSEDED và trả về danh sách firingId bị ảnh hưởng.
     */
    public List<Long> supersedeUserActiveAlarmsInGroup(
            Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                UPDATE alarm_recipient_states ars
                SET state = 'SUPERSEDED',
                    snooze_until = NULL
                FROM alarm_firings af
                JOIN events e ON e.id = af.event_id
                WHERE ars.firing_id = af.id
                  AND e.group_id = ?
                  AND af.status = 'ACTIVE'
                  AND ars.user_id = ?
                  AND ars.state IN ('PENDING', 'SNOOZED')
                RETURNING ars.firing_id
                """;
        List<Long> affected = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    affected.add(rs.getLong(1));
                }
            }
        }
        return affected;
    }

    /**
     * Quét lô báo thức đang SNOOZED đã đến hạn (snooze_until <= NOW()) bằng FOR UPDATE SKIP LOCKED.
     * Nếu phiên/sự kiện không còn hợp lệ hoặc occurrence_end <= NOW() -> tự dọn sang SUPERSEDED.
     */
    public List<ClaimedSnooze> claimDueSnoozes(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT ars.firing_id,
                           ars.user_id,
                           (af.status <> 'ACTIVE' OR e.status <> 'SCHEDULED' OR af.occurrence_end <= NOW()) AS expired
                    FROM alarm_recipient_states ars
                    JOIN alarm_firings af ON af.id = ars.firing_id
                    JOIN events e ON e.id = af.event_id
                    WHERE ars.state = 'SNOOZED'
                      AND ars.snooze_until <= NOW()
                    ORDER BY ars.snooze_until ASC
                    LIMIT ?
                    FOR UPDATE OF ars SKIP LOCKED
                ),
                updated AS (
                    UPDATE alarm_recipient_states ars
                    SET state = CASE WHEN due.expired THEN 'SUPERSEDED' ELSE 'PENDING' END,
                        snooze_until = NULL
                    FROM due
                    WHERE ars.firing_id = due.firing_id
                      AND ars.user_id = due.user_id
                    RETURNING ars.firing_id, ars.user_id, due.expired
                )
                SELECT u.user_id AS target_user_id,
                       u.expired AS expired_flag,
                       af.*,
                       e.title       AS event_title,
                       e.description AS event_description,
                       e.location    AS event_location,
                       e.meeting_url AS event_meeting_url,
                       e.group_id    AS group_id,
                       e.created_by  AS event_created_by,
                       g.name        AS group_name
                FROM updated u
                JOIN alarm_firings af ON af.id = u.firing_id
                JOIN events e ON e.id = af.event_id
                LEFT JOIN groups g ON g.id = e.group_id
                ORDER BY af.occurrence_start ASC, af.id ASC
                """;
        List<ClaimedSnooze> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(new ClaimedSnooze(
                            mapJoinedFiring(rs),
                            rs.getLong("target_user_id"),
                            rs.getBoolean("expired_flag")));
                }
            }
        }
        return results;
    }

    /**
     * Tìm các báo thức đang PENDING chưa kết thúc để nổ chuông bù khi người dùng vừa kết nối lại.
     */
    public List<AlarmFiring> findActivePendingFiringsForUser(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT af.*,
                       e.title       AS event_title,
                       e.description AS event_description,
                       e.location    AS event_location,
                       e.meeting_url AS event_meeting_url,
                       e.group_id    AS group_id,
                       e.created_by  AS event_created_by,
                       g.name        AS group_name
                FROM alarm_recipient_states ars
                JOIN alarm_firings af ON af.id = ars.firing_id
                JOIN events e ON e.id = af.event_id
                LEFT JOIN groups g ON g.id = e.group_id
                WHERE ars.user_id = ?
                  AND ars.state = 'PENDING'
                  AND af.status = 'ACTIVE'
                  AND e.status = 'SCHEDULED'
                  AND af.occurrence_end > NOW()
                ORDER BY af.fired_at DESC, af.id DESC
                """;
        List<AlarmFiring> list = new ArrayList<>();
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

    public List<Long> findGroupMemberIdsForFiring(Connection conn, Long groupId) throws SQLException {
        String sql = "SELECT user_id FROM group_members WHERE group_id = ? ORDER BY user_id ASC";
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        }
        return ids;
    }

    private static AlarmFiring mapBaseFiring(ResultSet rs) throws SQLException {
        AlarmFiring af = new AlarmFiring();
        af.setId(rs.getLong("id"));
        af.setEventId(rs.getLong("event_id"));
        af.setReminderId(JdbcUtil.getNullableLong(rs, "reminder_id"));
        af.setOccurrenceStart(JdbcUtil.getOffsetDateTime(rs, "occurrence_start"));
        af.setOccurrenceEnd(JdbcUtil.getOffsetDateTime(rs, "occurrence_end"));
        af.setRemindBeforeMinutes(rs.getInt("remind_before_minutes"));
        af.setStatus(AlarmFiringStatus.valueOf(rs.getString("status")));
        af.setFiredAt(JdbcUtil.getOffsetDateTime(rs, "fired_at"));
        return af;
    }

    private static AlarmFiring mapJoinedFiring(ResultSet rs) throws SQLException {
        AlarmFiring af = mapBaseFiring(rs);
        af.setEventTitle(rs.getString("event_title"));
        af.setEventDescription(rs.getString("event_description"));
        af.setEventLocation(rs.getString("event_location"));
        af.setEventMeetingUrl(rs.getString("event_meeting_url"));
        af.setGroupId(JdbcUtil.getNullableLong(rs, "group_id"));
        af.setEventCreatedBy(JdbcUtil.getNullableLong(rs, "event_created_by"));
        af.setGroupName(rs.getString("group_name"));
        return af;
    }

    private static AlarmRecipientState mapJoinedRecipient(ResultSet rs) throws SQLException {
        AlarmRecipientState st = new AlarmRecipientState();
        st.setFiringId(rs.getLong("firing_id"));
        st.setUserId(rs.getLong("user_id"));
        st.setState(AlarmRecipientStateCode.valueOf(rs.getString("state")));
        st.setSnoozeUntil(JdbcUtil.getOffsetDateTime(rs, "snooze_until"));
        int sm = rs.getInt("snooze_minutes");
        st.setSnoozeMinutes(rs.wasNull() ? null : sm);
        st.setSnoozeCount(rs.getInt("snooze_count"));
        st.setAckedAt(JdbcUtil.getOffsetDateTime(rs, "acked_at"));
        st.setLastPingedAt(JdbcUtil.getOffsetDateTime(rs, "last_pinged_at"));
        st.setLastPingedBy(JdbcUtil.getNullableLong(rs, "last_pinged_by"));
        st.setPingCount(rs.getInt("ping_count"));
        st.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        st.setUsername(rs.getString("username"));
        st.setFullName(rs.getString("full_name"));
        st.setAvatarUrl(rs.getString("avatar_url"));
        return st;
    }
}
