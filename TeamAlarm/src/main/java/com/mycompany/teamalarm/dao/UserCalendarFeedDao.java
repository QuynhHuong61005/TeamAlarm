package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.UserCalendarFeed;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * DAO truy cập bảng user_calendar_feeds (Secret iCal Feed URL).
 */
public class UserCalendarFeedDao {

    private final DatabaseManager db;

    public UserCalendarFeedDao() {
        this(DatabaseManager.getInstance());
    }

    public UserCalendarFeedDao(DatabaseManager db) {
        this.db = db;
    }

    public Optional<UserCalendarFeed> findByUserId(long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByUserId(conn, userId);
        }
    }

    public Optional<UserCalendarFeed> findByUserId(Connection conn, long userId) throws SQLException {
        String sql = "SELECT * FROM user_calendar_feeds WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public Optional<UserCalendarFeed> findByToken(String token) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByToken(conn, token);
        }
    }

    public Optional<UserCalendarFeed> findByToken(Connection conn, String token) throws SQLException {
        String sql = "SELECT * FROM user_calendar_feeds WHERE feed_token = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, token);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public UserCalendarFeed upsertToken(
            Connection conn,
            long userId,
            String feedToken,
            boolean includePersonal,
            boolean includeGroups) throws SQLException {
        String sql = """
                INSERT INTO user_calendar_feeds (user_id, feed_token, enabled, include_personal, include_groups, rotated_at)
                VALUES (?, ?, TRUE, ?, ?, NOW())
                ON CONFLICT (user_id) DO UPDATE SET
                    feed_token       = EXCLUDED.feed_token,
                    enabled          = TRUE,
                    include_personal = EXCLUDED.include_personal,
                    include_groups   = EXCLUDED.include_groups,
                    rotated_at       = NOW(),
                    updated_at       = NOW()
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, feedToken);
            ps.setBoolean(3, includePersonal);
            ps.setBoolean(4, includeGroups);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    public Optional<UserCalendarFeed> updateSettings(
            Connection conn,
            long userId,
            boolean enabled,
            boolean includePersonal,
            boolean includeGroups) throws SQLException {
        String sql = """
                UPDATE user_calendar_feeds
                SET enabled = ?, include_personal = ?, include_groups = ?, updated_at = NOW()
                WHERE user_id = ?
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, enabled);
            ps.setBoolean(2, includePersonal);
            ps.setBoolean(3, includeGroups);
            ps.setLong(4, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public boolean deleteByUserId(Connection conn, long userId) throws SQLException {
        String sql = "DELETE FROM user_calendar_feeds WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            return ps.executeUpdate() > 0;
        }
    }

    private static UserCalendarFeed mapRow(ResultSet rs) throws SQLException {
        UserCalendarFeed f = new UserCalendarFeed();
        f.setUserId(rs.getLong("user_id"));
        f.setFeedToken(rs.getString("feed_token"));
        f.setEnabled(rs.getBoolean("enabled"));
        f.setIncludePersonal(rs.getBoolean("include_personal"));
        f.setIncludeGroups(rs.getBoolean("include_groups"));
        f.setRotatedAt(JdbcUtil.getOffsetDateTime(rs, "rotated_at"));
        f.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return f;
    }
}
