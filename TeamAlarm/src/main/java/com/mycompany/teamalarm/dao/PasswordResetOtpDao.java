package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.PasswordResetOtp;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * DAO truy cập bảng password_reset_otps (quản lý OTP đặt lại mật khẩu an toàn trong Transaction).
 */
public class PasswordResetOtpDao {

    private final DatabaseManager db;

    public PasswordResetOtpDao() {
        this(DatabaseManager.getInstance());
    }

    public PasswordResetOtpDao(DatabaseManager db) {
        this.db = db;
    }

    public int invalidateActiveForUser(Connection conn, long userId) throws SQLException {
        String sql = "UPDATE password_reset_otps SET used_at = NOW() WHERE user_id = ? AND used_at IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            return ps.executeUpdate();
        }
    }

    public PasswordResetOtp insert(
            Connection conn,
            long userId,
            String otpHash,
            OffsetDateTime expiresAt,
            int maxAttempts) throws SQLException {
        String sql = """
                INSERT INTO password_reset_otps (user_id, otp_hash, expires_at, attempts, max_attempts)
                VALUES (?, ?, ?, 0, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, otpHash);
            JdbcUtil.setOffsetDateTime(ps, 3, expiresAt);
            ps.setInt(4, Math.max(1, maxAttempts));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    public Optional<PasswordResetOtp> findLatestActiveForUpdate(Connection conn, long userId) throws SQLException {
        String sql = """
                SELECT * FROM password_reset_otps
                WHERE user_id = ? AND used_at IS NULL
                ORDER BY created_at DESC, id DESC
                LIMIT 1
                FOR UPDATE
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public boolean incrementAttempts(Connection conn, long id, boolean markUsed) throws SQLException {
        String sql = markUsed
                ? "UPDATE password_reset_otps SET attempts = attempts + 1, used_at = NOW() WHERE id = ?"
                : "UPDATE password_reset_otps SET attempts = attempts + 1 WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean markUsed(Connection conn, long id) throws SQLException {
        String sql = "UPDATE password_reset_otps SET used_at = NOW() WHERE id = ? AND used_at IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public int deleteExpiredOlderThan(Connection conn, OffsetDateTime cutoff) throws SQLException {
        String sql = "DELETE FROM password_reset_otps WHERE (used_at IS NOT NULL OR expires_at < ?) AND created_at < ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            JdbcUtil.setOffsetDateTime(ps, 1, cutoff);
            JdbcUtil.setOffsetDateTime(ps, 2, cutoff);
            return ps.executeUpdate();
        }
    }

    public static PasswordResetOtp mapRow(ResultSet rs) throws SQLException {
        PasswordResetOtp row = new PasswordResetOtp();
        row.setId(rs.getLong("id"));
        row.setUserId(rs.getLong("user_id"));
        row.setOtpHash(rs.getString("otp_hash"));
        row.setExpiresAt(JdbcUtil.getOffsetDateTime(rs, "expires_at"));
        row.setAttempts(rs.getInt("attempts"));
        row.setMaxAttempts(rs.getInt("max_attempts"));
        row.setUsedAt(JdbcUtil.getOffsetDateTime(rs, "used_at"));
        row.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        return row;
    }
}
