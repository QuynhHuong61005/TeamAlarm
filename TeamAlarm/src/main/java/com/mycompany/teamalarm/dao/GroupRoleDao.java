package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.GroupRole;
import com.mycompany.teamalarm.model.GroupRoleCode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * DAO truy cập bảng group_roles (4 cấp vai trò phân quyền chuẩn 3NF: OWNER, ADMIN, EDITOR, VIEWER).
 */
public class GroupRoleDao {

    private final DatabaseManager db;

    public GroupRoleDao() {
        this(DatabaseManager.getInstance());
    }

    public GroupRoleDao(DatabaseManager db) {
        this.db = db;
    }

    public List<GroupRole> findAll() throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findAll(conn);
        }
    }

    public List<GroupRole> findAll(Connection conn) throws SQLException {
        String sql = """
                SELECT * FROM group_roles
                ORDER BY CASE code
                    WHEN 'OWNER'  THEN 1
                    WHEN 'ADMIN'  THEN 2
                    WHEN 'EDITOR' THEN 3
                    WHEN 'VIEWER' THEN 4
                    ELSE 5
                END
                """;
        List<GroupRole> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        }
        return list;
    }

    public Optional<GroupRole> findByCode(GroupRoleCode code) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByCode(conn, code);
        }
    }

    public Optional<GroupRole> findByCode(Connection conn, GroupRoleCode code) throws SQLException {
        String sql = "SELECT * FROM group_roles WHERE code = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, code.name());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public static GroupRole mapRow(ResultSet rs) throws SQLException {
        GroupRole role = new GroupRole();
        role.setCode(GroupRoleCode.valueOf(rs.getString("code")));
        role.setName(rs.getString("name"));
        role.setDescription(rs.getString("description"));
        role.setCanManageGroup(rs.getBoolean("can_manage_group"));
        role.setCanManageMembers(rs.getBoolean("can_manage_members"));
        role.setCanCreateEvent(rs.getBoolean("can_create_event"));
        role.setCanEditAnyEvent(rs.getBoolean("can_edit_any_event"));
        return role;
    }
}
