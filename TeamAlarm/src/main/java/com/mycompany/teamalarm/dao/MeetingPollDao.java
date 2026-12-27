package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.MeetingPollOption;
import com.mycompany.teamalarm.model.MeetingPollVote;
import com.mycompany.teamalarm.model.PollStatus;
import com.mycompany.teamalarm.model.PollVoteValue;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * DAO quản lý 3 bảng chuẩn 3NF: meeting_polls, meeting_poll_options, meeting_poll_votes.
 */
public class MeetingPollDao {

    private final DatabaseManager db;

    public MeetingPollDao() {
        this(DatabaseManager.getInstance());
    }

    public MeetingPollDao(DatabaseManager db) {
        this.db = db;
    }

    public MeetingPoll insertPoll(Connection conn, MeetingPoll poll) throws SQLException {
        String sql = """
                INSERT INTO meeting_polls
                    (group_id, created_by, title, description, location, meeting_url, color, duration_minutes, deadline_at, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, poll.getGroupId());
            ps.setLong(2, poll.getCreatedBy());
            ps.setString(3, poll.getTitle());
            ps.setString(4, poll.getDescription());
            ps.setString(5, poll.getLocation());
            ps.setString(6, poll.getMeetingUrl());
            ps.setString(7, poll.getColor() != null ? poll.getColor() : "#2563EB");
            ps.setInt(8, poll.getDurationMinutes());
            JdbcUtil.setOffsetDateTime(ps, 9, poll.getDeadlineAt());
            ps.setString(10, (poll.getStatus() != null ? poll.getStatus() : PollStatus.OPEN).name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                poll.setId(rs.getLong(1));
                return poll;
            }
        }
    }

    public void insertOptions(Connection conn, Long pollId, List<MeetingPollOption> options) throws SQLException {
        String sql = """
                INSERT INTO meeting_poll_options (poll_id, start_time, end_time)
                VALUES (?, ?, ?)
                RETURNING id, created_at
                """;
        for (MeetingPollOption opt : options) {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, pollId);
                JdbcUtil.setOffsetDateTime(ps, 2, opt.getStartTime());
                JdbcUtil.setOffsetDateTime(ps, 3, opt.getEndTime());
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    opt.setId(rs.getLong("id"));
                    opt.setPollId(pollId);
                    opt.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
                }
            }
        }
    }

    public Optional<MeetingPoll> findById(Connection conn, Long pollId, Long viewerUserId) throws SQLException {
        String sql = """
                SELECT p.*,
                       g.name      AS group_name,
                       u.username  AS creator_username,
                       u.full_name AS creator_full_name,
                       fu.full_name AS finalized_by_full_name,
                       (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = p.group_id) AS total_members
                FROM meeting_polls p
                JOIN groups g ON g.id = p.group_id
                JOIN users u ON u.id = p.created_by
                LEFT JOIN users fu ON fu.id = p.finalized_by
                WHERE p.id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, pollId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                MeetingPoll poll = mapPollRow(rs);
                hydrateOptionsAndVotes(conn, List.of(poll), viewerUserId);
                return Optional.of(poll);
            }
        }
    }

    public Optional<MeetingPoll> findByIdForUpdate(Connection conn, Long pollId) throws SQLException {
        String sql = "SELECT * FROM meeting_polls WHERE id = ? FOR UPDATE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, pollId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                MeetingPoll p = new MeetingPoll();
                p.setId(rs.getLong("id"));
                p.setGroupId(rs.getLong("group_id"));
                p.setCreatedBy(rs.getLong("created_by"));
                p.setTitle(rs.getString("title"));
                p.setDescription(rs.getString("description"));
                p.setLocation(rs.getString("location"));
                p.setMeetingUrl(rs.getString("meeting_url"));
                p.setColor(rs.getString("color"));
                p.setDurationMinutes(rs.getInt("duration_minutes"));
                p.setDeadlineAt(JdbcUtil.getOffsetDateTime(rs, "deadline_at"));
                p.setStatus(PollStatus.valueOf(rs.getString("status")));
                p.setFinalizedOptionId(JdbcUtil.getNullableLong(rs, "finalized_option_id"));
                p.setFinalizedEventId(JdbcUtil.getNullableLong(rs, "finalized_event_id"));
                p.setFinalizedBy(JdbcUtil.getNullableLong(rs, "finalized_by"));
                p.setFinalizedAt(JdbcUtil.getOffsetDateTime(rs, "finalized_at"));
                p.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
                p.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
                return Optional.of(p);
            }
        }
    }

    public List<MeetingPoll> findPollsForUser(
            Connection conn, Long userId, Long groupIdFilter, PollStatus statusFilter) throws SQLException {
        StringBuilder sql = new StringBuilder("""
                SELECT p.*,
                       g.name       AS group_name,
                       u.username   AS creator_username,
                       u.full_name  AS creator_full_name,
                       fu.full_name AS finalized_by_full_name,
                       (SELECT COUNT(*) FROM group_members gm2 WHERE gm2.group_id = p.group_id) AS total_members
                FROM meeting_polls p
                JOIN group_members gm ON gm.group_id = p.group_id AND gm.user_id = ?
                JOIN groups g ON g.id = p.group_id
                JOIN users u ON u.id = p.created_by
                LEFT JOIN users fu ON fu.id = p.finalized_by
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        params.add(userId);
        if (groupIdFilter != null) {
            sql.append(" AND p.group_id = ?");
            params.add(groupIdFilter);
        }
        if (statusFilter != null) {
            sql.append(" AND p.status = ?");
            params.add(statusFilter.name());
        }
        sql.append(" ORDER BY CASE p.status WHEN 'OPEN' THEN 1 WHEN 'CLOSED' THEN 2 ELSE 3 END, p.created_at DESC, p.id DESC");

        List<MeetingPoll> polls = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    polls.add(mapPollRow(rs));
                }
            }
        }
        if (!polls.isEmpty()) {
            hydrateOptionsAndVotes(conn, polls, userId);
        }
        return polls;
    }

    public int countUnvotedOpenPolls(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT COUNT(*)
                FROM meeting_polls p
                JOIN group_members gm ON gm.group_id = p.group_id AND gm.user_id = ?
                WHERE p.status = 'OPEN'
                  AND (p.deadline_at IS NULL OR p.deadline_at > NOW())
                  AND NOT EXISTS (
                      SELECT 1
                      FROM meeting_poll_options o
                      JOIN meeting_poll_votes v ON v.option_id = o.id
                      WHERE o.poll_id = p.id
                        AND v.user_id = ?
                  )
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public Set<Long> findOptionIdsForPoll(Connection conn, Long pollId) throws SQLException {
        String sql = "SELECT id FROM meeting_poll_options WHERE poll_id = ?";
        Set<Long> ids = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, pollId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        }
        return ids;
    }

    public Optional<MeetingPollOption> findOptionByIdAndPollId(Connection conn, Long optionId, Long pollId)
            throws SQLException {
        String sql = "SELECT * FROM meeting_poll_options WHERE id = ? AND poll_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, optionId);
            ps.setLong(2, pollId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                MeetingPollOption opt = new MeetingPollOption();
                opt.setId(rs.getLong("id"));
                opt.setPollId(rs.getLong("poll_id"));
                opt.setStartTime(JdbcUtil.getOffsetDateTime(rs, "start_time"));
                opt.setEndTime(JdbcUtil.getOffsetDateTime(rs, "end_time"));
                opt.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
                return Optional.of(opt);
            }
        }
    }

    public void upsertVote(Connection conn, Long optionId, Long userId, PollVoteValue voteValue) throws SQLException {
        String sql = """
                INSERT INTO meeting_poll_votes (option_id, user_id, vote_value, voted_at)
                VALUES (?, ?, ?, NOW())
                ON CONFLICT (option_id, user_id) DO UPDATE SET
                    vote_value = EXCLUDED.vote_value,
                    voted_at   = NOW()
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, optionId);
            ps.setLong(2, userId);
            ps.setString(3, voteValue.name());
            ps.executeUpdate();
        }
    }

    public void deleteVote(Connection conn, Long optionId, Long userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM meeting_poll_votes WHERE option_id = ? AND user_id = ?")) {
            ps.setLong(1, optionId);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public Map<Long, PollVoteValue> findVotesByOptionId(Connection conn, Long optionId) throws SQLException {
        String sql = "SELECT user_id, vote_value FROM meeting_poll_votes WHERE option_id = ?";
        Map<Long, PollVoteValue> map = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, optionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getLong("user_id"), PollVoteValue.valueOf(rs.getString("vote_value")));
                }
            }
        }
        return map;
    }

    public void updateStatus(Connection conn, Long pollId, PollStatus status, boolean clearExpiredDeadline)
            throws SQLException {
        String sql = clearExpiredDeadline
                ? """
                  UPDATE meeting_polls
                  SET status = ?,
                      deadline_at = CASE WHEN deadline_at IS NOT NULL AND deadline_at <= NOW() THEN NULL ELSE deadline_at END
                  WHERE id = ?
                  """
                : "UPDATE meeting_polls SET status = ? WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setLong(2, pollId);
            ps.executeUpdate();
        }
    }

    public void markFinalized(
            Connection conn, Long pollId, Long optionId, Long eventId, Long finalizedBy) throws SQLException {
        String sql = """
                UPDATE meeting_polls
                SET status = 'FINALIZED',
                    finalized_option_id = ?,
                    finalized_event_id = ?,
                    finalized_by = ?,
                    finalized_at = NOW()
                WHERE id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, optionId);
            ps.setLong(2, eventId);
            ps.setLong(3, finalizedBy);
            ps.setLong(4, pollId);
            ps.executeUpdate();
        }
    }

    public void deletePoll(Connection conn, Long pollId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM meeting_polls WHERE id = ?")) {
            ps.setLong(1, pollId);
            ps.executeUpdate();
        }
    }

    /**
     * Khi thành viên rời/bị xóa khỏi nhóm: xóa phiếu bầu của họ trong các Poll chưa chốt (OPEN/CLOSED).
     */
    public int deleteVotesByUserInUnfinalizedGroupPolls(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                DELETE FROM meeting_poll_votes v
                USING meeting_poll_options o, meeting_polls p
                WHERE v.option_id = o.id
                  AND o.poll_id = p.id
                  AND p.group_id = ?
                  AND p.status IN ('OPEN', 'CLOSED')
                  AND v.user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            return ps.executeUpdate();
        }
    }

    /**
     * Quét lô Poll đã hết hạn deadline_at <= NOW() bằng FOR UPDATE SKIP LOCKED và chuyển OPEN -> CLOSED.
     */
    public List<MeetingPoll> claimExpiredOpenPolls(Connection conn, int batchSize) throws SQLException {
        String sql = """
                WITH due AS (
                    SELECT id
                    FROM meeting_polls
                    WHERE status = 'OPEN'
                      AND deadline_at IS NOT NULL
                      AND deadline_at <= NOW()
                    ORDER BY deadline_at ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                ),
                closed AS (
                    UPDATE meeting_polls p
                    SET status = 'CLOSED'
                    FROM due
                    WHERE p.id = due.id
                    RETURNING p.*
                )
                SELECT c.*,
                       g.name       AS group_name,
                       u.username   AS creator_username,
                       u.full_name  AS creator_full_name,
                       fu.full_name AS finalized_by_full_name,
                       (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = c.group_id) AS total_members
                FROM closed c
                JOIN groups g ON g.id = c.group_id
                JOIN users u ON u.id = c.created_by
                LEFT JOIN users fu ON fu.id = c.finalized_by
                ORDER BY c.deadline_at ASC
                """;
        List<MeetingPoll> closedPolls = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, batchSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    closedPolls.add(mapPollRow(rs));
                }
            }
        }
        if (!closedPolls.isEmpty()) {
            hydrateOptionsAndVotes(conn, closedPolls, null);
        }
        return closedPolls;
    }

    private void hydrateOptionsAndVotes(Connection conn, List<MeetingPoll> polls, Long viewerUserId)
            throws SQLException {
        Map<Long, MeetingPoll> pollById = new LinkedHashMap<>();
        Long[] pollIds = new Long[polls.size()];
        for (int i = 0; i < polls.size(); i++) {
            MeetingPoll p = polls.get(i);
            p.setOptions(new ArrayList<>());
            pollById.put(p.getId(), p);
            pollIds[i] = p.getId();
        }

        Map<Long, MeetingPollOption> optById = new LinkedHashMap<>();
        Array pollArray = conn.createArrayOf("bigint", pollIds);
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT * FROM meeting_poll_options
                WHERE poll_id = ANY(?)
                ORDER BY start_time ASC, id ASC
                """)) {
            ps.setArray(1, pollArray);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MeetingPollOption opt = new MeetingPollOption();
                    opt.setId(rs.getLong("id"));
                    opt.setPollId(rs.getLong("poll_id"));
                    opt.setStartTime(JdbcUtil.getOffsetDateTime(rs, "start_time"));
                    opt.setEndTime(JdbcUtil.getOffsetDateTime(rs, "end_time"));
                    opt.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
                    optById.put(opt.getId(), opt);
                    MeetingPoll owner = pollById.get(opt.getPollId());
                    if (owner != null) {
                        owner.getOptions().add(opt);
                    }
                }
            }
        } finally {
            pollArray.free();
        }

        if (optById.isEmpty()) {
            return;
        }

        Map<Long, Set<Long>> votersByPoll = new HashMap<>();
        Array optArray = conn.createArrayOf("bigint", optById.keySet().toArray(new Long[0]));
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT v.*, u.username, u.full_name, u.avatar_url
                FROM meeting_poll_votes v
                JOIN users u ON u.id = v.user_id
                WHERE v.option_id = ANY(?)
                ORDER BY CASE v.vote_value
                    WHEN 'YES'       THEN 1
                    WHEN 'IF_NEEDED' THEN 2
                    WHEN 'NO'        THEN 3
                    ELSE 4
                END, u.full_name ASC
                """)) {
            ps.setArray(1, optArray);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MeetingPollVote v = new MeetingPollVote();
                    v.setOptionId(rs.getLong("option_id"));
                    v.setUserId(rs.getLong("user_id"));
                    v.setVoteValue(PollVoteValue.valueOf(rs.getString("vote_value")));
                    v.setVotedAt(JdbcUtil.getOffsetDateTime(rs, "voted_at"));
                    v.setUsername(rs.getString("username"));
                    v.setFullName(rs.getString("full_name"));
                    v.setAvatarUrl(rs.getString("avatar_url"));

                    MeetingPollOption opt = optById.get(v.getOptionId());
                    if (opt != null) {
                        opt.getVotes().add(v);
                        switch (v.getVoteValue()) {
                            case YES -> opt.setYesCount(opt.getYesCount() + 1);
                            case IF_NEEDED -> opt.setIfNeededCount(opt.getIfNeededCount() + 1);
                            case NO -> opt.setNoCount(opt.getNoCount() + 1);
                        }
                        votersByPoll.computeIfAbsent(opt.getPollId(), k -> new HashSet<>()).add(v.getUserId());
                    }
                }
            }
        } finally {
            optArray.free();
        }

        for (MeetingPoll p : polls) {
            Set<Long> voters = votersByPoll.getOrDefault(p.getId(), Set.of());
            p.setVoterCount(voters.size());
            p.setCurrentUserVoted(viewerUserId != null && voters.contains(viewerUserId));
        }
    }

    private static MeetingPoll mapPollRow(ResultSet rs) throws SQLException {
        MeetingPoll p = new MeetingPoll();
        p.setId(rs.getLong("id"));
        p.setGroupId(rs.getLong("group_id"));
        p.setGroupName(rs.getString("group_name"));
        p.setCreatedBy(rs.getLong("created_by"));
        p.setCreatorUsername(rs.getString("creator_username"));
        p.setCreatorFullName(rs.getString("creator_full_name"));
        p.setTitle(rs.getString("title"));
        p.setDescription(rs.getString("description"));
        p.setLocation(rs.getString("location"));
        p.setMeetingUrl(rs.getString("meeting_url"));
        p.setColor(rs.getString("color"));
        p.setDurationMinutes(rs.getInt("duration_minutes"));
        p.setDeadlineAt(JdbcUtil.getOffsetDateTime(rs, "deadline_at"));
        p.setStatus(PollStatus.valueOf(rs.getString("status")));
        p.setFinalizedOptionId(JdbcUtil.getNullableLong(rs, "finalized_option_id"));
        p.setFinalizedEventId(JdbcUtil.getNullableLong(rs, "finalized_event_id"));
        p.setFinalizedBy(JdbcUtil.getNullableLong(rs, "finalized_by"));
        p.setFinalizedByFullName(rs.getString("finalized_by_full_name"));
        p.setFinalizedAt(JdbcUtil.getOffsetDateTime(rs, "finalized_at"));
        p.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        p.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        p.setTotalMembers(rs.getInt("total_members"));
        return p;
    }
}
