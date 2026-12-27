package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.GroupInviteLink;
import com.mycompany.teamalarm.model.GroupRoleCode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * DAO truy cập bảng group_invite_links (quản lý link/mã mời tham gia nhóm).
 */
public class GroupInviteLinkDao {

    private final DatabaseManager db;

    public GroupInviteLinkDao() {
        this(DatabaseManager.getInstance());
    }

    public GroupInviteLinkDao(DatabaseManager db) {
        this.db = db;
    }

    public GroupInviteLink insert(
            Connection conn,
            long groupId,
            long createdBy,
            String code,
            GroupRoleCode intendedRole,
            Integer maxUses,
            OffsetDateTime expiresAt) throws SQLException {
        String sql = """
                INSERT INTO group_invite_links (group_id, created_by, code, intended_role, max_uses, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id
                """;
        long id;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, createdBy);
            ps.setString(3, code);
            ps.setString(4, intendedRole.name());
            if (maxUses == null) {
                ps.setNull(5, Types.INTEGER);
            } else {
                ps.setInt(5, maxUses);
            }
            JdbcUtil.setOffsetDateTime(ps, 6, expiresAt);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        return findById(conn, id).orElseThrow();
    }

    public Optional<GroupInviteLink> findById(Connection conn, long id) throws SQLException {
        String sql = baseJoinedSelect() + " WHERE l.id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoined(rs)) : Optional.empty();
            }
        }
    }

    public Optional<GroupInviteLink> findByCode(String code) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByCode(conn, code);
        }
    }

    public Optional<GroupInviteLink> findByCode(Connection conn, String code) throws SQLException {
        String sql = baseJoinedSelect() + " WHERE UPPER(l.code) = UPPER(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoined(rs)) : Optional.empty();
            }
        }
    }

    public Optional<GroupInviteLink> findByCodeForUpdate(Connection conn, String code) throws SQLException {
        String sql = """
                SELECT l.*, g.name AS group_name, g.description AS group_description,
                       u.full_name AS creator_full_name,
                       (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = g.id) AS member_count
                FROM group_invite_links l
                JOIN groups g ON g.id = l.group_id
                JOIN users u ON u.id = l.created_by
                WHERE UPPER(l.code) = UPPER(?)
                FOR UPDATE OF l
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoined(rs)) : Optional.empty();
            }
        }
    }

    public List<GroupInviteLink> findByGroup(Connection conn, long groupId) throws SQLException {
        String sql = baseJoinedSelect() + " WHERE l.group_id = ? ORDER BY l.created_at DESC, l.id DESC";
        List<GroupInviteLink> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoined(rs));
                }
            }
        }
        return list;
    }

    public boolean incrementUseCount(Connection conn, long id) throws SQLException {
        String sql = "UPDATE group_invite_links SET use_count = use_count + 1 WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean revoke(Connection conn, long id) throws SQLException {
        String sql = "UPDATE group_invite_links SET revoked_at = NOW() WHERE id = ? AND revoked_at IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    private static String baseJoinedSelect() {
        return """
                SELECT l.*, g.name AS group_name, g.description AS group_description,
                       u.full_name AS creator_full_name,
                       (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = g.id) AS member_count
                FROM group_invite_links l
                JOIN groups g ON g.id = l.group_id
                JOIN users u ON u.id = l.created_by
                """;
    }

    private static GroupInviteLink mapJoined(ResultSet rs) throws SQLException {
        GroupInviteLink link = new GroupInviteLink();
        link.setId(rs.getLong("id"));
        link.setGroupId(rs.getLong("group_id"));
        link.setGroupName(rs.getString("group_name"));
        link.setGroupDescription(rs.getString("group_description"));
        link.setMemberCount(rs.getInt("member_count"));
        link.setCreatedBy(rs.getLong("created_by"));
        link.setCreatorFullName(rs.getString("creator_full_name"));
        link.setCode(rs.getString("code"));
        link.setIntendedRole(GroupRoleCode.valueOf(rs.getString("intended_role")));
        int maxUses = rs.getInt("max_uses");
        link.setMaxUses(rs.wasNull() ? null : maxUses);
        link.setUseCount(rs.getInt("use_count"));
        link.setExpiresAt(JdbcUtil.getOffsetDateTime(rs, "expires_at"));
        link.setRevokedAt(JdbcUtil.getOffsetDateTime(rs, "revoked_at"));
        link.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        return link;
    }
}
