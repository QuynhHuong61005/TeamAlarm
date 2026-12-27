package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.model.User;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Trung tâm tập trung toàn bộ luật phân quyền của TeamAlarm:
 * - Thứ bậc nhóm: OWNER (4) > ADMIN (3) > EDITOR (2) > VIEWER (1)
 * - Lịch cá nhân: chỉ duy nhất người tạo (createdBy == actorId) được xem/sửa/xóa
 * - SUPER_ADMIN: chỉ quản trị tài khoản hệ thống, không can thiệp lịch cá nhân hoặc nhóm không tham gia.
 */
public final class PermissionGuard {

    private final GroupDao groupDao;

    public PermissionGuard(GroupDao groupDao) {
        this.groupDao = groupDao;
    }

    public static int roleRank(GroupRoleCode role) {
        if (role == null) {
            return 0;
        }
        return switch (role) {
            case OWNER -> 4;
            case ADMIN -> 3;
            case EDITOR -> 2;
            case VIEWER -> 1;
        };
    }

    public GroupMember requireGroupMember(Connection conn, Long groupId, Long userId) throws SQLException {
        return groupDao.findMember(conn, groupId, userId)
                .orElseThrow(() -> new ServiceException(
                        ErrorCode.FORBIDDEN,
                        "Bạn không phải thành viên của nhóm này"));
    }

    public void requireCanManageGroup(GroupMember actor) {
        if (!actor.isCanManageGroup()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Chỉ Chủ nhóm (OWNER) mới có quyền thực hiện thao tác quản lý nhóm này");
        }
    }

    public void requireCanManageTargetRole(GroupMember actor, GroupRoleCode targetRole) {
        if (!actor.isCanManageMembers()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Bạn không có quyền quản lý thành viên trong nhóm này");
        }
        if (roleRank(actor.getRoleCode()) <= roleRank(targetRole)) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Bạn chỉ được thao tác với vai trò thấp hơn vai trò hiện tại của mình (" + actor.getRoleCode() + ")");
        }
    }

    public void requireCanCreateGroupEvent(GroupMember actor) {
        if (!actor.isCanCreateEvent()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Vai trò " + actor.getRoleCode() + " chỉ được xem và RSVP, không có quyền tạo lịch nhóm");
        }
    }

    public void requireCanViewEvent(Connection conn, Event event, Long actorId) throws SQLException {
        if (event.isPersonal()) {
            if (!event.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền xem lịch cá nhân của người khác");
            }
            return;
        }
        requireGroupMember(conn, event.getGroupId(), actorId);
    }

    public void requireCanEditEvent(Connection conn, Event event, Long actorId) throws SQLException {
        if (event.isPersonal()) {
            if (!event.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền chỉnh sửa lịch cá nhân của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, event.getGroupId(), actorId);
        boolean isOwnerOrAdmin = member.isCanEditAnyEvent();
        boolean isCreatorWithWrite = member.isCanCreateEvent() && event.getCreatedBy().equals(actorId);
        if (!isOwnerOrAdmin && !isCreatorWithWrite) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Bạn không có quyền chỉnh sửa hoặc hủy lịch trình này");
        }
    }

    public void requireCanHardDeleteEvent(Connection conn, Event event, Long actorId) throws SQLException {
        if (event.isPersonal()) {
            if (!event.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền xóa lịch cá nhân của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, event.getGroupId(), actorId);
        if (!member.isCanManageGroup()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Chỉ Chủ nhóm (OWNER) mới được xóa vĩnh viễn lịch nhóm đã hủy");
        }
        if (event.getStatus() != EventStatus.CANCELLED) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Lịch nhóm cần được hủy mềm (CANCELLED) trước khi xóa vĩnh viễn để đồng bộ cho thành viên offline");
        }
    }

    public void requireSuperAdmin(User actor) {
        if (actor == null || actor.getSystemRole() != SystemRole.SUPER_ADMIN) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Chỉ quản trị viên hệ thống (SUPER_ADMIN) mới có quyền thực hiện thao tác này");
        }
    }

    // ==================== PHÂN QUYỀN CÔNG VIỆC (TASKS) ====================

    public void requireCanViewTask(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            if (!task.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền xem công việc cá nhân của người khác");
            }
            return;
        }
        requireGroupMember(conn, task.getGroupId(), actorId);
    }

    public GroupMember requireCanCreateGroupTask(Connection conn, Long groupId, Long actorId) throws SQLException {
        GroupMember member = requireGroupMember(conn, groupId, actorId);
        if (!member.isCanCreateEvent()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Vai trò " + member.getRoleCode() + " không có quyền tạo công việc nhóm");
        }
        return member;
    }

    public void requireCanEditTask(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            if (!task.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền sửa công việc cá nhân của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        boolean isOwnerOrAdmin = member.isCanEditAnyEvent();
        boolean isCreatorWithWrite = member.isCanCreateEvent() && task.getCreatedBy().equals(actorId);
        if (!isOwnerOrAdmin && !isCreatorWithWrite) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Bạn không có quyền chỉnh sửa thông tin chính của công việc này");
        }
    }

    public void requireCanDeleteTask(Connection conn, Task task, Long actorId) throws SQLException {
        requireCanEditTask(conn, task, actorId);
    }

    public void requireCanUpdateTaskStatus(Connection conn, Task task, Long actorId, TaskStatus targetStatus)
            throws SQLException {
        if (task.isPersonal()) {
            if (!task.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền đổi trạng thái công việc cá nhân của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        if (member.isCanEditAnyEvent()) {
            return;
        }
        boolean isAssignee = task.getAssigneeId() != null && task.getAssigneeId().equals(actorId);
        boolean isCreatorEditor = member.isCanCreateEvent() && task.getCreatedBy().equals(actorId);
        if (member.getRoleCode() == GroupRoleCode.VIEWER) {
            if (!isAssignee) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Người xem chỉ được cập nhật trạng thái công việc được giao cho mình");
            }
            if (targetStatus == TaskStatus.CANCELLED) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Người xem (VIEWER) không có quyền hủy công việc nhóm");
            }
            return;
        }
        if (!isCreatorEditor && !isAssignee) {
            throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn chỉ được cập nhật trạng thái công việc mình tạo hoặc được giao");
        }
    }

    public void requireCanEditTaskChecklist(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            if (!task.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền chỉnh sửa việc con của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        if (member.isCanEditAnyEvent()) {
            return;
        }
        boolean isAssignee = task.getAssigneeId() != null && task.getAssigneeId().equals(actorId);
        boolean isCreatorEditor = member.isCanCreateEvent() && task.getCreatedBy().equals(actorId);
        if (member.getRoleCode() == GroupRoleCode.VIEWER || (!isCreatorEditor && !isAssignee)) {
            throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền thêm, sửa hoặc xóa việc con của công việc này");
        }
    }

    public void requireCanToggleTaskChecklist(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            if (!task.getCreatedBy().equals(actorId)) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền đánh dấu việc con của người khác");
            }
            return;
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        if (member.isCanEditAnyEvent()) {
            return;
        }
        boolean isAssignee = task.getAssigneeId() != null && task.getAssigneeId().equals(actorId);
        boolean isCreatorEditor = member.isCanCreateEvent() && task.getCreatedBy().equals(actorId);
        if (!isCreatorEditor && !isAssignee) {
            throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền đánh dấu việc con của công việc này");
        }
    }

    public void requireCanTimeblockTask(Connection conn, Task task, Long actorId) throws SQLException {
        requireCanToggleTaskChecklist(conn, task, actorId);
    }

    public void requireCanClaimTask(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể nhận việc trên công việc cá nhân");
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        if (!member.isCanCreateEvent()) {
            throw new ServiceException(
                    ErrorCode.FORBIDDEN,
                    "Vai trò " + member.getRoleCode() + " không có quyền nhận việc chưa phân công");
        }
        if (task.getAssigneeId() != null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Công việc này đã có người phụ trách");
        }
        if (task.getStatus() == TaskStatus.DONE || task.getStatus() == TaskStatus.CANCELLED) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể nhận công việc đã hoàn thành hoặc đã hủy");
        }
    }

    public void requireCanPingTask(Connection conn, Task task, Long actorId) throws SQLException {
        if (task.isPersonal()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không hỗ trợ Ping thúc trên công việc cá nhân");
        }
        GroupMember member = requireGroupMember(conn, task.getGroupId(), actorId);
        if (member.isCanEditAnyEvent()) {
            return;
        }
        if (member.isCanCreateEvent() && task.getCreatedBy().equals(actorId)
                && task.getAssigneeId() != null && !task.getAssigneeId().equals(actorId)) {
            return;
        }
        throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền Ping thúc công việc này");
    }
}
