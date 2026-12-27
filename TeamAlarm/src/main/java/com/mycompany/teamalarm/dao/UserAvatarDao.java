package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.UserAvatar;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * DAO truy cập bảng user_avatars lưu ảnh đại diện đã nén trực tiếp trong PostgreSQL.
 */
public class UserAvatarDao {

    private final DatabaseManager db;

    public UserAvatarDao() {
        this(DatabaseManager.getInstance());
    }

    public UserAvatarDao(DatabaseManager db) {
        this.db = db;
    }

    public UserAvatar upsert(Connection conn, UserAvatar avatar) throws SQLException {
        String sql = """
                INSERT INTO user_avatars (user_id, content_type, image_data, size_bytes, etag)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET
                    content_type = EXCLUDED.content_type,
                    image_data   = EXCLUDED.image_data,
                    size_bytes   = EXCLUDED.size_bytes,
                    etag         = EXCLUDED.etag,
                    updated_at   = NOW()
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, avatar.getUserId());
            ps.setString(2, avatar.getContentType());
            ps.setBytes(3, avatar.getImageData());
            ps.setInt(4, avatar.getImageData().length);
            ps.setString(5, avatar.getEtag());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    public Optional<UserAvatar> findByUserId(long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByUserId(conn, userId);
        }
    }

    public Optional<UserAvatar> findByUserId(Connection conn, long userId) throws SQLException {
        String sql = "SELECT * FROM user_avatars WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public boolean deleteByUserId(Connection conn, long userId) throws SQLException {
        String sql = "DELETE FROM user_avatars WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public static UserAvatar mapRow(ResultSet rs) throws SQLException {
        UserAvatar a = new UserAvatar();
        a.setUserId(rs.getLong("user_id"));
        a.setContentType(rs.getString("content_type"));
        a.setImageData(rs.getBytes("image_data"));
        a.setSizeBytes(rs.getInt("size_bytes"));
        a.setEtag(rs.getString("etag"));
        a.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return a;
    }
}
