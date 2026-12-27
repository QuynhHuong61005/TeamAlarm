package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * DAO truy cập bảng users.
 * Mọi phương thức đều có bản nhận Connection (để ghép chung Transaction) và bản tự lấy Connection từ HikariCP.
 */
public class UserDao {

    private final DatabaseManager db;

    public UserDao() {
        this(DatabaseManager.getInstance());
    }

    public UserDao(DatabaseManager db) {
        this.db = db;
    }

    public User insert(User user) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return insert(conn, user);
        }
    }

    public User insert(Connection conn, User user) throws SQLException {
        String sql = """
                INSERT INTO users (username, email, password_hash, full_name, avatar_url, system_role, status)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, user.getUsername());
            ps.setString(2, user.getEmail());
            ps.setString(3, user.getPasswordHash());
            ps.setString(4, user.getFullName());
            ps.setString(5, user.getAvatarUrl());
            ps.setString(6, (user.getSystemRole() != null ? user.getSystemRole() : SystemRole.USER).name());
            ps.setString(7, (user.getStatus() != null ? user.getStatus() : UserStatus.ACTIVE).name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    public Optional<User> findById(Long id) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findById(conn, id);
        }
    }

    public Optional<User> findById(Connection conn, Long id) throws SQLException {
        String sql = "SELECT * FROM users WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public Optional<User> findByUsername(String username) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByUsername(conn, username);
        }
    }

    public Optional<User> findByUsername(Connection conn, String username) throws SQLException {
        String sql = "SELECT * FROM users WHERE LOWER(username) = LOWER(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public Optional<User> findByEmail(String email) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByEmail(conn, email);
        }
    }

    public Optional<User> findByEmail(Connection conn, String email) throws SQLException {
        String sql = "SELECT * FROM users WHERE LOWER(email) = LOWER(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public List<User> searchActiveUsers(String keyword, int limit) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return searchActiveUsers(conn, keyword, limit);
        }
    }

    public List<User> searchActiveUsers(Connection conn, String keyword, int limit) throws SQLException {
        String sql = """
                SELECT * FROM users
                WHERE status = 'ACTIVE'
                  AND (username ILIKE ? OR email ILIKE ? OR full_name ILIKE ?)
                ORDER BY full_name ASC
                LIMIT ?
                """;
        String pattern = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        List<User> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, pattern);
            ps.setString(2, pattern);
            ps.setString(3, pattern);
            ps.setInt(4, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public List<User> findAll() throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findAll(conn);
        }
    }

    public List<User> findAll(Connection conn) throws SQLException {
        String sql = "SELECT * FROM users ORDER BY id ASC";
        List<User> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        }
        return list;
    }

    public Optional<User> updateProfile(Long userId, String fullName, String avatarUrl) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateProfile(conn, userId, fullName, avatarUrl);
        }
    }

    public Optional<User> updateProfile(Connection conn, Long userId, String fullName, String avatarUrl) throws SQLException {
        String sql = "UPDATE users SET full_name = ?, avatar_url = ? WHERE id = ? RETURNING *";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setString(2, avatarUrl);
            ps.setLong(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public Optional<User> updateFullName(Long userId, String fullName) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateFullName(conn, userId, fullName);
        }
    }

    public Optional<User> updateFullName(Connection conn, Long userId, String fullName) throws SQLException {
        String sql = "UPDATE users SET full_name = ? WHERE id = ? RETURNING *";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public Optional<User> updateAvatarUrl(Connection conn, Long userId, String avatarUrl) throws SQLException {
        String sql = "UPDATE users SET avatar_url = ? WHERE id = ? RETURNING *";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, avatarUrl);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public boolean updatePasswordHash(Long userId, String newPasswordHash) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updatePasswordHash(conn, userId, newPasswordHash);
        }
    }

    public boolean updatePasswordHash(Connection conn, Long userId, String newPasswordHash) throws SQLException {
        String sql = "UPDATE users SET password_hash = ? WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newPasswordHash);
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public long countBySystemRole(SystemRole role) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return countBySystemRole(conn, role);
        }
    }

    public long countBySystemRole(Connection conn, SystemRole role) throws SQLException {
        String sql = "SELECT COUNT(*) FROM users WHERE system_role = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, role.name());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    public boolean updateStatus(Long userId, UserStatus status) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateStatus(conn, userId, status);
        }
    }

    public boolean updateStatus(Connection conn, Long userId, UserStatus status) throws SQLException {
        String sql = "UPDATE users SET status = ? WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public static User mapRow(ResultSet rs) throws SQLException {
        User u = new User();
        u.setId(rs.getLong("id"));
        u.setUsername(rs.getString("username"));
        u.setEmail(rs.getString("email"));
        u.setPasswordHash(rs.getString("password_hash"));
        u.setFullName(rs.getString("full_name"));
        u.setAvatarUrl(rs.getString("avatar_url"));
        u.setSystemRole(SystemRole.valueOf(rs.getString("system_role")));
        u.setStatus(UserStatus.valueOf(rs.getString("status")));
        u.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        u.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return u;
    }
}
