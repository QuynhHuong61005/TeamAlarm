package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * DAO quản lý bảng groups và group_members (có SELECT JOIN tránh N+1 query
 * và hỗ trợ chuyển nhượng OWNER nguyên tử hạ chủ cũ xuống ADMIN).
 */
public class GroupDao {

    private final DatabaseManager db;

    public GroupDao() {
        this(DatabaseManager.getInstance());
    }

    public GroupDao(DatabaseManager db) {
        this.db = db;
    }

    /**
     * Tạo nhóm mới và tự động gán người tạo làm OWNER trong cùng một Transaction nguyên tử.
     */
    public Group createGroupWithOwner(Group group) throws SQLException {
        return db.inTransaction(conn -> createGroupWithOwner(conn, group));
    }

    public Group createGroupWithOwner(Connection conn, Group group) throws SQLException {
        String insertGroupSql = """
                INSERT INTO groups (name, description, created_by)
                VALUES (?, ?, ?)
                RETURNING *
                """;
        Group created;
        try (PreparedStatement ps = conn.prepareStatement(insertGroupSql)) {
            ps.setString(1, group.getName());
            ps.setString(2, group.getDescription());
            ps.setLong(3, group.getCreatedBy());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                created = mapGroupBase(rs);
            }
        }
        addMember(conn, created.getId(), created.getCreatedBy(), GroupRoleCode.OWNER);
        created.setCurrentUserRole(GroupRoleCode.OWNER);
        created.setMemberCount(1);
        return created;
    }

    public Optional<Group> findById(Long groupId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findById(conn, groupId);
        }
    }

    public Optional<Group> findById(Connection conn, Long groupId) throws SQLException {
        String sql = """
                SELECT g.*,
                       u.username  AS creator_username,
                       u.full_name AS creator_full_name,
                       (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = g.id) AS member_count
                FROM groups g
                JOIN users u ON u.id = g.created_by
                WHERE g.id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                Group g = mapGroupBase(rs);
                g.setCreatorUsername(rs.getString("creator_username"));
                g.setCreatorFullName(rs.getString("creator_full_name"));
                g.setMemberCount(rs.getInt("member_count"));
                return Optional.of(g);
            }
        }
    }

    public List<Group> findGroupsByUserId(Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findGroupsByUserId(conn, userId);
        }
    }

    public List<Group> findGroupsByUserId(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT g.*,
                       u.username   AS creator_username,
                       u.full_name  AS creator_full_name,
                       my_gm.role_code AS current_user_role,
                       (SELECT COUNT(*) FROM group_members gm2 WHERE gm2.group_id = g.id) AS member_count
                FROM groups g
                JOIN group_members my_gm ON my_gm.group_id = g.id AND my_gm.user_id = ?
                JOIN users u ON u.id = g.created_by
                ORDER BY g.name ASC
                """;
        List<Group> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Group g = mapGroupBase(rs);
                    g.setCreatorUsername(rs.getString("creator_username"));
                    g.setCreatorFullName(rs.getString("creator_full_name"));
                    g.setCurrentUserRole(GroupRoleCode.valueOf(rs.getString("current_user_role")));
                    g.setMemberCount(rs.getInt("member_count"));
                    list.add(g);
                }
            }
        }
        return list;
    }

    public Optional<Group> updateGroup(Long groupId, String name, String description) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateGroup(conn, groupId, name, description);
        }
    }

    public Optional<Group> updateGroup(Connection conn, Long groupId, String name, String description) throws SQLException {
        String sql = "UPDATE groups SET name = ?, description = ? WHERE id = ? RETURNING *";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, description);
            ps.setLong(3, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapGroupBase(rs)) : Optional.empty();
            }
        }
    }

    public boolean deleteGroup(Long groupId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return deleteGroup(conn, groupId);
        }
    }

    public boolean deleteGroup(Connection conn, Long groupId) throws SQLException {
        String sql = "DELETE FROM groups WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            return ps.executeUpdate() > 0;
        }
    }

    public void addMember(Long groupId, Long userId, GroupRoleCode roleCode) throws SQLException {
        try (Connection conn = db.getConnection()) {
            addMember(conn, groupId, userId, roleCode);
        }
    }

    public void addMember(Connection conn, Long groupId, Long userId, GroupRoleCode roleCode) throws SQLException {
        String sql = """
                INSERT INTO group_members (group_id, user_id, role_code)
                VALUES (?, ?, ?)
                ON CONFLICT (group_id, user_id) DO UPDATE SET role_code = EXCLUDED.role_code
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            ps.setString(3, roleCode.name());
            ps.executeUpdate();
        }
    }

    public Optional<GroupMember> findMember(Long groupId, Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findMember(conn, groupId, userId);
        }
    }

    public Optional<GroupMember> findMember(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = """
                SELECT gm.*,
                       u.username, u.full_name, u.email, u.avatar_url,
                       gr.name AS role_name,
                       gr.can_manage_group, gr.can_manage_members,
                       gr.can_create_event, gr.can_edit_any_event
                FROM group_members gm
                JOIN users u ON u.id = gm.user_id
                JOIN group_roles gr ON gr.code = gm.role_code
                WHERE gm.group_id = ? AND gm.user_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapMemberJoined(rs)) : Optional.empty();
            }
        }
    }

    public List<GroupMember> findMembers(Long groupId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findMembers(conn, groupId);
        }
    }

    public List<GroupMember> findMembers(Connection conn, Long groupId) throws SQLException {
        String sql = """
                SELECT gm.*,
                       u.username, u.full_name, u.email, u.avatar_url,
                       gr.name AS role_name,
                       gr.can_manage_group, gr.can_manage_members,
                       gr.can_create_event, gr.can_edit_any_event
                FROM group_members gm
                JOIN users u ON u.id = gm.user_id
                JOIN group_roles gr ON gr.code = gm.role_code
                WHERE gm.group_id = ?
                ORDER BY CASE gm.role_code
                    WHEN 'OWNER'  THEN 1
                    WHEN 'ADMIN'  THEN 2
                    WHEN 'EDITOR' THEN 3
                    WHEN 'VIEWER' THEN 4
                    ELSE 5
                END, u.full_name ASC
                """;
        List<GroupMember> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapMemberJoined(rs));
                }
            }
        }
        return list;
    }

    public boolean updateMemberRole(Long groupId, Long userId, GroupRoleCode newRole) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return updateMemberRole(conn, groupId, userId, newRole);
        }
    }

    public boolean updateMemberRole(Connection conn, Long groupId, Long userId, GroupRoleCode newRole) throws SQLException {
        if (newRole == GroupRoleCode.OWNER) {
            throw new IllegalArgumentException("Để đổi OWNER hãy dùng hàm transferOwnership nhằm đảm bảo tính duy nhất của chủ nhóm.");
        }
        String sql = "UPDATE group_members SET role_code = ? WHERE group_id = ? AND user_id = ? AND role_code <> 'OWNER'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newRole.name());
            ps.setLong(2, groupId);
            ps.setLong(3, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean removeMember(Long groupId, Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return removeMember(conn, groupId, userId);
        }
    }

    public boolean removeMember(Connection conn, Long groupId, Long userId) throws SQLException {
        String sql = "DELETE FROM group_members WHERE group_id = ? AND user_id = ? AND role_code <> 'OWNER'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * Chuyển nhượng quyền Chủ nhóm (OWNER):
     * Hạ chủ nhóm cũ xuống ADMIN trước (tránh vi phạm Partial Unique Index uq_group_single_owner),
     * sau đó nâng thành viên mới lên OWNER trong cùng 1 Transaction.
     */
    public void transferOwnership(Long groupId, Long currentOwnerId, Long newOwnerId) throws SQLException {
        db.inTransaction(conn -> {
            transferOwnership(conn, groupId, currentOwnerId, newOwnerId);
            return null;
        });
    }

    public void transferOwnership(Connection conn, Long groupId, Long currentOwnerId, Long newOwnerId) throws SQLException {
        if (currentOwnerId.equals(newOwnerId)) {
            return;
        }
        String demoteSql = "UPDATE group_members SET role_code = 'ADMIN' WHERE group_id = ? AND user_id = ? AND role_code = 'OWNER'";
        try (PreparedStatement ps = conn.prepareStatement(demoteSql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, currentOwnerId);
            if (ps.executeUpdate() != 1) {
                throw new SQLException("Người chuyển quyền không phải OWNER hiện tại của nhóm id=" + groupId);
            }
        }

        String promoteSql = "UPDATE group_members SET role_code = 'OWNER' WHERE group_id = ? AND user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(promoteSql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, newOwnerId);
            if (ps.executeUpdate() != 1) {
                throw new SQLException("Người nhận quyền không phải thành viên của nhóm id=" + groupId);
            }
        }
    }

    /**
     * Tìm toàn bộ user_id cùng thuộc ít nhất một nhóm với userId (bao gồm cả chính userId nếu có nhóm).
     */
    public Set<Long> findCoMemberUserIds(Long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findCoMemberUserIds(conn, userId);
        }
    }

    public Set<Long> findCoMemberUserIds(Connection conn, Long userId) throws SQLException {
        String sql = """
                SELECT DISTINCT gm2.user_id
                FROM group_members gm1
                JOIN group_members gm2 ON gm1.group_id = gm2.group_id
                WHERE gm1.user_id = ?
                """;
        Set<Long> ids = new LinkedHashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        }
        return ids;
    }

    private static Group mapGroupBase(ResultSet rs) throws SQLException {
        Group g = new Group();
        g.setId(rs.getLong("id"));
        g.setName(rs.getString("name"));
        g.setDescription(rs.getString("description"));
        g.setCreatedBy(rs.getLong("created_by"));
        g.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        g.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return g;
    }

    private static GroupMember mapMemberJoined(ResultSet rs) throws SQLException {
        GroupMember gm = new GroupMember();
        gm.setGroupId(rs.getLong("group_id"));
        gm.setUserId(rs.getLong("user_id"));
        gm.setRoleCode(GroupRoleCode.valueOf(rs.getString("role_code")));
        gm.setJoinedAt(JdbcUtil.getOffsetDateTime(rs, "joined_at"));
        gm.setUsername(rs.getString("username"));
        gm.setFullName(rs.getString("full_name"));
        gm.setEmail(rs.getString("email"));
        gm.setAvatarUrl(rs.getString("avatar_url"));
        gm.setRoleName(rs.getString("role_name"));
        gm.setCanManageGroup(rs.getBoolean("can_manage_group"));
        gm.setCanManageMembers(rs.getBoolean("can_manage_members"));
        gm.setCanCreateEvent(rs.getBoolean("can_create_event"));
        gm.setCanEditAnyEvent(rs.getBoolean("can_edit_any_event"));
        return gm;
    }
}
