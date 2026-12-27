package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.GroupInvitation;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.InvitationStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * DAO quản lý bảng group_invitations (kèm Transaction chấp nhận lời mời -> tự thêm vào group_members).
 */
public class GroupInvitationDao {

    private static final String SELECT_JOINED = """
            SELECT gi.*,
                   g.name          AS group_name,
                   inv_r.username  AS inviter_username,
                   inv_r.full_name AS inviter_full_name,
                   inv_e.username  AS invitee_username,
                   inv_e.full_name AS invitee_full_name
            FROM group_invitations gi
            JOIN groups g    ON g.id = gi.group_id
            JOIN users inv_r ON inv_r.id = gi.inviter_id
            JOIN users inv_e ON inv_e.id = gi.invitee_id
            """;

    private final DatabaseManager db;

    public GroupInvitationDao() {
        this(DatabaseManager.getInstance());
    }

    public GroupInvitationDao(DatabaseManager db) {
        this.db = db;
    }

    public GroupInvitation insert(GroupInvitation invitation) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return insert(conn, invitation);
        }
    }

    public GroupInvitation insert(Connection conn, GroupInvitation invitation) throws SQLException {
        GroupRoleCode role = invitation.getIntendedRole() != null ? invitation.getIntendedRole() : GroupRoleCode.EDITOR;
        if (role == GroupRoleCode.OWNER) {
            throw new IllegalArgumentException("Không thể gửi lời mời trực tiếp với vai trò OWNER");
        }
        String sql = """
                INSERT INTO group_invitations (group_id, inviter_id, invitee_id, intended_role, status)
                VALUES (?, ?, ?, ?, 'PENDING')
                RETURNING id
                """;
        long newId;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, invitation.getGroupId());
            ps.setLong(2, invitation.getInviterId());
            ps.setLong(3, invitation.getInviteeId());
            ps.setString(4, role.name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                newId = rs.getLong("id");
            }
        }
        return findById(conn, newId).orElseThrow();
    }

    public Optional<GroupInvitation> findById(Long id) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findById(conn, id);
        }
    }

    public Optional<GroupInvitation> findById(Connection conn, Long id) throws SQLException {
        String sql = SELECT_JOINED + " WHERE gi.id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapJoinedRow(rs)) : Optional.empty();
            }
        }
    }

    public List<GroupInvitation> findPendingByInvitee(Long inviteeId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findPendingByInvitee(conn, inviteeId);
        }
    }

    public List<GroupInvitation> findPendingByInvitee(Connection conn, Long inviteeId) throws SQLException {
        String sql = SELECT_JOINED + " WHERE gi.invitee_id = ? AND gi.status = 'PENDING' ORDER BY gi.created_at DESC";
        List<GroupInvitation> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, inviteeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    public List<GroupInvitation> findByGroup(Long groupId, InvitationStatus statusFilter) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByGroup(conn, groupId, statusFilter);
        }
    }

    public List<GroupInvitation> findByGroup(Connection conn, Long groupId, InvitationStatus statusFilter) throws SQLException {
        StringBuilder sql = new StringBuilder(SELECT_JOINED).append(" WHERE gi.group_id = ?");
        if (statusFilter != null) {
            sql.append(" AND gi.status = ?");
        }
        sql.append(" ORDER BY gi.created_at DESC");

        List<GroupInvitation> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, groupId);
            if (statusFilter != null) {
                ps.setString(2, statusFilter.name());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapJoinedRow(rs));
                }
            }
        }
        return list;
    }

    /**
     * Chấp nhận lời mời: cập nhật trạng thái ACCEPTED và thêm người được mời vào group_members trong cùng 1 Transaction.
     */
    public boolean acceptInvitation(Long invitationId, Long inviteeId) throws SQLException {
        return db.inTransaction(conn -> acceptInvitation(conn, invitationId, inviteeId));
    }

    public boolean acceptInvitation(Connection conn, Long invitationId, Long inviteeId) throws SQLException {
        String updateSql = """
                UPDATE group_invitations
                SET status = 'ACCEPTED', responded_at = NOW()
                WHERE id = ? AND invitee_id = ? AND status = 'PENDING'
                RETURNING group_id, intended_role
                """;
        long groupId;
        GroupRoleCode intendedRole;
        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
            ps.setLong(1, invitationId);
            ps.setLong(2, inviteeId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                groupId = rs.getLong("group_id");
                intendedRole = GroupRoleCode.valueOf(rs.getString("intended_role"));
            }
        }

        String insertMemberSql = """
                INSERT INTO group_members (group_id, user_id, role_code)
                VALUES (?, ?, ?)
                ON CONFLICT (group_id, user_id) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(insertMemberSql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, inviteeId);
            ps.setString(3, intendedRole.name());
            ps.executeUpdate();
        }
        return true;
    }

    public boolean rejectInvitation(Long invitationId, Long inviteeId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return rejectInvitation(conn, invitationId, inviteeId);
        }
    }

    public boolean rejectInvitation(Connection conn, Long invitationId, Long inviteeId) throws SQLException {
        String sql = """
                UPDATE group_invitations
                SET status = 'REJECTED', responded_at = NOW()
                WHERE id = ? AND invitee_id = ? AND status = 'PENDING'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, invitationId);
            ps.setLong(2, inviteeId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean cancelInvitation(Long invitationId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return cancelInvitation(conn, invitationId);
        }
    }

    public boolean cancelInvitation(Connection conn, Long invitationId) throws SQLException {
        String sql = """
                UPDATE group_invitations
                SET status = 'CANCELLED', responded_at = NOW()
                WHERE id = ? AND status = 'PENDING'
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, invitationId);
            return ps.executeUpdate() > 0;
        }
    }

    private static GroupInvitation mapJoinedRow(ResultSet rs) throws SQLException {
        GroupInvitation gi = new GroupInvitation();
        gi.setId(rs.getLong("id"));
        gi.setGroupId(rs.getLong("group_id"));
        gi.setInviterId(rs.getLong("inviter_id"));
        gi.setInviteeId(rs.getLong("invitee_id"));
        gi.setIntendedRole(GroupRoleCode.valueOf(rs.getString("intended_role")));
        gi.setStatus(InvitationStatus.valueOf(rs.getString("status")));
        gi.setCreatedAt(JdbcUtil.getOffsetDateTime(rs, "created_at"));
        gi.setRespondedAt(JdbcUtil.getOffsetDateTime(rs, "responded_at"));
        gi.setGroupName(rs.getString("group_name"));
        gi.setInviterUsername(rs.getString("inviter_username"));
        gi.setInviterFullName(rs.getString("inviter_full_name"));
        gi.setInviteeUsername(rs.getString("invitee_username"));
        gi.setInviteeFullName(rs.getString("invitee_full_name"));
        return gi;
    }
}
