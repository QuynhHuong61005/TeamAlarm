package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.TaskAlarmDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupInvitation;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRole;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.InvitationStatus;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.ws.SessionRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ quản lý Nhóm, Thành viên, Lời mời và Phân quyền 4 cấp (OWNER > ADMIN > EDITOR > VIEWER).
 * - Tự động đồng bộ thành viên vào/rời nhóm trên các lịch nhóm chưa diễn ra (SCHEDULED, start_time > NOW()).
 * - Tự động ghi Notification trong cùng Transaction và chỉ phát Realtime SAU KHI commit.
 */
public class GroupService {

    private final DatabaseManager db;
    private final UserDao userDao;
    private final GroupRoleDao roleDao;
    private final GroupDao groupDao;
    private final GroupInvitationDao invitationDao;
    private final EventParticipantDao participantDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;
    private final AlarmFiringDao alarmFiringDao;
    private final MeetingPollDao meetingPollDao;
    private final SessionRegistry sessionRegistry;
    private final TaskDao taskDao;
    private final TaskAlarmDao taskAlarmDao;

    public GroupService(
            DatabaseManager db,
            UserDao userDao,
            GroupRoleDao roleDao,
            GroupDao groupDao,
            GroupInvitationDao invitationDao,
            EventParticipantDao participantDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher) {
        this(db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, permissionGuard, realtimePublisher,
                new AlarmFiringDao(db), new MeetingPollDao(db), null);
    }

    public GroupService(
            DatabaseManager db,
            UserDao userDao,
            GroupRoleDao roleDao,
            GroupDao groupDao,
            GroupInvitationDao invitationDao,
            EventParticipantDao participantDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            AlarmFiringDao alarmFiringDao) {
        this(db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, permissionGuard, realtimePublisher,
                alarmFiringDao, new MeetingPollDao(db), null);
    }

    public GroupService(
            DatabaseManager db,
            UserDao userDao,
            GroupRoleDao roleDao,
            GroupDao groupDao,
            GroupInvitationDao invitationDao,
            EventParticipantDao participantDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            AlarmFiringDao alarmFiringDao,
            MeetingPollDao meetingPollDao) {
        this(db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, permissionGuard, realtimePublisher,
                alarmFiringDao, meetingPollDao, null);
    }

    public GroupService(
            DatabaseManager db,
            UserDao userDao,
            GroupRoleDao roleDao,
            GroupDao groupDao,
            GroupInvitationDao invitationDao,
            EventParticipantDao participantDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            AlarmFiringDao alarmFiringDao,
            MeetingPollDao meetingPollDao,
            SessionRegistry sessionRegistry) {
        this.db = db;
        this.userDao = userDao;
        this.roleDao = roleDao;
        this.groupDao = groupDao;
        this.invitationDao = invitationDao;
        this.participantDao = participantDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
        this.alarmFiringDao = (alarmFiringDao != null) ? alarmFiringDao : new AlarmFiringDao(db);
        this.meetingPollDao = (meetingPollDao != null) ? meetingPollDao : new MeetingPollDao(db);
        this.sessionRegistry = sessionRegistry;
        this.taskDao = new TaskDao(db);
        this.taskAlarmDao = new TaskAlarmDao(db);
    }

    public List<GroupRole> getAllRoles() {
        try {
            return roleDao.findAll();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải danh mục vai trò nhóm", e);
        }
    }

    public Group createGroup(Long actorId, String name, String description) {
        String cleanName = trimToNull(name);
        if (cleanName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tên nhóm không được để trống");
        }
        try {
            Group created = db.inTransaction(conn -> {
                Group group = new Group(cleanName, trimToNull(description), actorId);
                return groupDao.createGroupWithOwner(conn, group);
            });
            realtimePublisher.onGroupChanged("CREATED", created.getId(), Set.of(actorId));
            return created;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo nhóm", e);
        }
    }

    public List<Group> getMyGroups(Long actorId) {
        try {
            return groupDao.findGroupsByUserId(actorId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải danh sách nhóm", e);
        }
    }

    public Group getGroupDetail(Long actorId, Long groupId) {
        try (Connection conn = db.getConnection()) {
            GroupMember member = permissionGuard.requireGroupMember(conn, groupId, actorId);
            Group group = groupDao.findById(conn, groupId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm"));
            group.setCurrentUserRole(member.getRoleCode());
            return group;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải thông tin nhóm", e);
        }
    }

    public List<GroupMember> getGroupMembers(Long actorId, Long groupId) {
        try (Connection conn = db.getConnection()) {
            permissionGuard.requireGroupMember(conn, groupId, actorId);
            return groupDao.findMembers(conn, groupId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải danh sách thành viên", e);
        }
    }

    public Group updateGroup(Long actorId, Long groupId, String name, String description) {
        String cleanName = trimToNull(name);
        if (cleanName == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tên nhóm không được để trống");
        }
        try {
            record Outcome(Group group, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                permissionGuard.requireCanManageGroup(actor);

                Group updated = groupDao.updateGroup(conn, groupId, cleanName, trimToNull(description))
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm"));
                updated.setCurrentUserRole(actor.getRoleCode());
                Set<Long> memberIds = collectMemberIds(conn, groupId);
                updated.setMemberCount(memberIds.size());
                return new Outcome(updated, memberIds);
            });
            realtimePublisher.onGroupChanged("UPDATED", groupId, outcome.memberIds());
            return outcome.group();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi cập nhật thông tin nhóm", e);
        }
    }

    public void deleteGroup(Long actorId, Long groupId) {
        try {
            record Outcome(Set<Long> memberIds, java.util.Map<Long, Set<Long>> dismissedFirings) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                permissionGuard.requireCanManageGroup(actor);

                Set<Long> ids = collectMemberIds(conn, groupId);
                java.util.Map<Long, Set<Long>> dismissed = alarmFiringDao.findActiveDismissalsInGroup(conn, groupId);
                if (!groupDao.deleteGroup(conn, groupId)) {
                    throw new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm");
                }
                return new Outcome(ids, dismissed);
            });
            realtimePublisher.onGroupChanged("DELETED", groupId, outcome.memberIds());
            for (var e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), "CANCELLED", null, e.getValue());
            }
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi xóa nhóm", e);
        }
    }

    public GroupInvitation inviteMember(Long actorId, Long groupId, String targetUsernameOrEmail, GroupRoleCode intendedRole) {
        String identifier = trimToNull(targetUsernameOrEmail);
        if (identifier == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vui lòng nhập username hoặc email người cần mời");
        }
        GroupRoleCode role = (intendedRole != null) ? intendedRole : GroupRoleCode.EDITOR;
        if (role == GroupRoleCode.OWNER) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể mời trực tiếp với vai trò OWNER");
        }

        try {
            record Outcome(GroupInvitation invitation, Notification notification) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                permissionGuard.requireCanManageTargetRole(actor, role);

                Optional<User> opt = identifier.contains("@")
                        ? userDao.findByEmail(conn, identifier)
                        : userDao.findByUsername(conn, identifier);
                if (opt.isEmpty() && !identifier.contains("@")) {
                    opt = userDao.findByEmail(conn, identifier);
                }
                User invitee = opt.orElseThrow(() ->
                        new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng: " + identifier));

                if (invitee.getId().equals(actorId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Bạn không thể tự mời chính mình");
                }
                if (invitee.getStatus() == UserStatus.LOCKED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể mời tài khoản đang bị khóa");
                }
                if (groupDao.findMember(conn, groupId, invitee.getId()).isPresent()) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Người dùng đã là thành viên của nhóm");
                }

                List<GroupInvitation> pending = invitationDao.findByGroup(conn, groupId, InvitationStatus.PENDING);
                boolean alreadyPending = pending.stream().anyMatch(gi -> gi.getInviteeId().equals(invitee.getId()));
                if (alreadyPending) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Người dùng đang có lời mời chờ phản hồi trong nhóm này");
                }

                GroupInvitation saved = invitationDao.insert(conn, new GroupInvitation(groupId, actorId, invitee.getId(), role));
                String msg = String.format("%s đã mời bạn tham gia nhóm \"%s\" với vai trò %s.",
                        actor.getFullName(), saved.getGroupName(), role.name());
                Notification notif = notificationDao.insert(conn, new Notification(
                        invitee.getId(), null, null, NotificationType.GROUP_INVITE,
                        "Lời mời tham gia nhóm", msg));
                return new Outcome(saved, notif);
            });

            realtimePublisher.onNotificationsCreated(List.of(outcome.notification()));
            realtimePublisher.onGroupChanged("INVITATION_SENT", groupId, Set.of(outcome.invitation().getInviteeId()));
            return outcome.invitation();
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Người dùng đang có lời mời chờ phản hồi trong nhóm này", e);
            }
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi gửi lời mời nhóm", e);
        }
    }

    public List<GroupInvitation> getMyPendingInvitations(Long actorId) {
        try {
            return invitationDao.findPendingByInvitee(actorId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải lời mời chờ phản hồi", e);
        }
    }

    public List<GroupInvitation> getGroupInvitations(Long actorId, Long groupId, InvitationStatus statusFilter) {
        try (Connection conn = db.getConnection()) {
            GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
            if (!actor.isCanManageMembers()) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền xem danh sách lời mời của nhóm");
            }
            return invitationDao.findByGroup(conn, groupId, statusFilter);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải danh sách lời mời nhóm", e);
        }
    }

    public GroupMember acceptInvitation(Long actorId, Long invitationId) {
        try {
            record Outcome(GroupMember member, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupInvitation inv = invitationDao.findById(conn, invitationId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy lời mời"));
                if (!inv.getInviteeId().equals(actorId)) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không phải người nhận lời mời này");
                }
                if (inv.getStatus() != InvitationStatus.PENDING) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Lời mời không còn ở trạng thái chờ (PENDING)");
                }
                if (!invitationDao.acceptInvitation(conn, invitationId, actorId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể chấp nhận lời mời này");
                }

                // Đồng bộ tự động người mới vào các lịch nhóm tương lai (SCHEDULED, start_time > NOW())
                participantDao.addUserToFutureGroupEvents(conn, inv.getGroupId(), actorId);

                GroupMember joined = groupDao.findMember(conn, inv.getGroupId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.INTERNAL_ERROR, "Không thể tải thông tin thành viên sau khi tham gia"));
                Set<Long> memberIds = collectMemberIds(conn, inv.getGroupId());
                return new Outcome(joined, memberIds);
            });

            realtimePublisher.onGroupChanged("MEMBER_JOINED", outcome.member().getGroupId(), outcome.memberIds());
            return outcome.member();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi chấp nhận lời mời", e);
        }
    }

    public void rejectInvitation(Long actorId, Long invitationId) {
        try {
            db.inTransaction(conn -> {
                GroupInvitation inv = invitationDao.findById(conn, invitationId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy lời mời"));
                if (!inv.getInviteeId().equals(actorId)) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không phải người nhận lời mời này");
                }
                if (!invitationDao.rejectInvitation(conn, invitationId, actorId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Lời mời không còn ở trạng thái chờ (PENDING)");
                }
                return null;
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi từ chối lời mời", e);
        }
    }

    public void cancelInvitation(Long actorId, Long invitationId) {
        try {
            db.inTransaction(conn -> {
                GroupInvitation inv = invitationDao.findById(conn, invitationId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy lời mời"));
                GroupMember actor = permissionGuard.requireGroupMember(conn, inv.getGroupId(), actorId);
                permissionGuard.requireCanManageTargetRole(actor, inv.getIntendedRole());
                if (!invitationDao.cancelInvitation(conn, invitationId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Lời mời không còn ở trạng thái chờ (PENDING)");
                }
                return null;
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi thu hồi lời mời", e);
        }
    }

    public GroupMember changeMemberRole(Long actorId, Long groupId, Long targetUserId, GroupRoleCode newRole) {
        if (newRole == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Vai trò mới không hợp lệ");
        }
        if (newRole == GroupRoleCode.OWNER) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Để chuyển quyền Chủ nhóm (OWNER), hãy sử dụng chức năng chuyển nhượng quyền sở hữu");
        }

        try {
            record Outcome(GroupMember updated, Notification notif, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                GroupMember target = groupDao.findMember(conn, groupId, targetUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy thành viên trong nhóm"));

                // Kiểm tra thứ bậc chặt cho CẢ vai trò hiện tại lẫn vai trò mới
                permissionGuard.requireCanManageTargetRole(actor, target.getRoleCode());
                permissionGuard.requireCanManageTargetRole(actor, newRole);

                if (!groupDao.updateMemberRole(conn, groupId, targetUserId, newRole)) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Không thể thay đổi vai trò của thành viên này");
                }
                Group group = groupDao.findById(conn, groupId).orElseThrow();
                String msg = String.format("Vai trò của bạn trong nhóm \"%s\" đã được đổi từ %s sang %s.",
                        group.getName(), target.getRoleCode().name(), newRole.name());
                Notification notif = notificationDao.insert(conn, new Notification(
                        targetUserId, null, null, NotificationType.ROLE_CHANGED,
                        "Thay đổi quyền trong nhóm", msg));
                GroupMember updated = groupDao.findMember(conn, groupId, targetUserId).orElseThrow();
                return new Outcome(updated, notif, collectMemberIds(conn, groupId));
            });

            realtimePublisher.onNotificationsCreated(List.of(outcome.notif()));
            realtimePublisher.onGroupChanged("ROLE_CHANGED", groupId, outcome.memberIds());
            return outcome.updated();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đổi vai trò thành viên", e);
        }
    }

    private record AlarmCleanup(
            Long firingId, Long eventId, java.time.OffsetDateTime occurrenceStart, List<AlarmRecipientState> roster) {
    }

    public void removeMember(Long actorId, Long groupId, Long targetUserId) {
        if (actorId.equals(targetUserId)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Để tự rời nhóm, hãy sử dụng chức năng rời nhóm");
        }
        try {
            record Outcome(
                    Notification notif,
                    List<Notification> adminTaskNotifs,
                    Set<Long> notifyUserIds,
                    List<AlarmCleanup> alarmCleanups,
                    List<TaskDao.UnassignedTaskInfo> unassignedTasks,
                    List<Long> supersededTaskFiringIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                GroupMember target = groupDao.findMember(conn, groupId, targetUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy thành viên trong nhóm"));
                permissionGuard.requireCanManageTargetRole(actor, target.getRoleCode());

                Set<Long> affectedIds = collectMemberIds(conn, groupId);
                if (!groupDao.removeMember(conn, groupId, targetUserId)) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Không thể xóa thành viên này khỏi nhóm");
                }
                participantDao.removeUserFromFutureGroupEvents(conn, groupId, targetUserId);
                meetingPollDao.deleteVotesByUserInUnfinalizedGroupPolls(conn, groupId, targetUserId);
                List<AlarmCleanup> cleanups = collectAlarmCleanups(conn, groupId, targetUserId);
                List<TaskDao.UnassignedTaskInfo> unassigned = taskDao.unassignUserOpenTasksInGroup(conn, groupId, targetUserId);
                List<Long> taskFiringIds = taskAlarmDao.supersedeUserActiveAlarmsInGroup(conn, groupId, targetUserId);

                Group group = groupDao.findById(conn, groupId).orElseThrow();
                String msg = String.format("Bạn đã bị xóa khỏi nhóm \"%s\".", group.getName());
                Notification notif = notificationDao.insert(conn, new Notification(
                        targetUserId, null, null, NotificationType.ROLE_CHANGED,
                        "Cập nhật thành viên nhóm", msg));
                List<Notification> adminNotifs = notifyAdminsOfUnassignedTasks(conn, groupId, group.getName(), unassigned);
                return new Outcome(notif, adminNotifs, affectedIds, cleanups, unassigned, taskFiringIds);
            });

            List<Notification> allNotifs = new java.util.ArrayList<>();
            allNotifs.add(outcome.notif());
            allNotifs.addAll(outcome.adminTaskNotifs());
            realtimePublisher.onNotificationsCreated(allNotifs);
            realtimePublisher.onGroupChanged("MEMBER_REMOVED", groupId, outcome.notifyUserIds());
            Set<Long> remainingIds = new LinkedHashSet<>(outcome.notifyUserIds());
            remainingIds.remove(targetUserId);
            for (AlarmCleanup c : outcome.alarmCleanups()) {
                realtimePublisher.onAlarmDismissed(c.firingId(), "SUPERSEDED", null, Set.of(targetUserId));
                if (!remainingIds.isEmpty()) {
                    realtimePublisher.onAlarmStateChanged(
                            c.firingId(), c.eventId(), c.occurrenceStart(), c.roster(), remainingIds);
                }
            }
            for (Long tfid : outcome.supersededTaskFiringIds()) {
                realtimePublisher.onTaskAlarmDismissed(tfid, "SUPERSEDED", null, Set.of(targetUserId));
            }
            if (!remainingIds.isEmpty()) {
                for (TaskDao.UnassignedTaskInfo info : outcome.unassignedTasks()) {
                    realtimePublisher.onTaskChanged("UPDATED", null, info.taskId(), groupId, null, remainingIds);
                }
            }
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa thành viên", e);
        }
    }

    public void leaveGroup(Long actorId, Long groupId) {
        try {
            record Outcome(
                    String eventType,
                    Set<Long> notifyUserIds,
                    List<AlarmCleanup> alarmCleanups,
                    java.util.Map<Long, Set<Long>> dismissedOnDelete,
                    List<Notification> adminTaskNotifs,
                    List<TaskDao.UnassignedTaskInfo> unassignedTasks,
                    List<Long> supersededTaskFiringIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                List<GroupMember> members = groupDao.findMembers(conn, groupId);
                Set<Long> allIds = members.stream()
                        .map(GroupMember::getUserId)
                        .collect(Collectors.toCollection(LinkedHashSet::new));

                if (actor.getRoleCode() == GroupRoleCode.OWNER) {
                    if (members.size() > 1) {
                        throw new ServiceException(
                                ErrorCode.VALIDATION_ERROR,
                                "Chủ nhóm (OWNER) phải chuyển nhượng quyền sở hữu trước khi rời nhóm");
                    }
                    java.util.Map<Long, Set<Long>> dismissed = alarmFiringDao.findActiveDismissalsInGroup(conn, groupId);
                    groupDao.deleteGroup(conn, groupId);
                    return new Outcome("DELETED", allIds, List.of(), dismissed, List.of(), List.of(), List.of());
                }

                groupDao.removeMember(conn, groupId, actorId);
                participantDao.removeUserFromFutureGroupEvents(conn, groupId, actorId);
                meetingPollDao.deleteVotesByUserInUnfinalizedGroupPolls(conn, groupId, actorId);
                List<AlarmCleanup> cleanups = collectAlarmCleanups(conn, groupId, actorId);
                List<TaskDao.UnassignedTaskInfo> unassigned = taskDao.unassignUserOpenTasksInGroup(conn, groupId, actorId);
                List<Long> taskFiringIds = taskAlarmDao.supersedeUserActiveAlarmsInGroup(conn, groupId, actorId);
                Group group = groupDao.findById(conn, groupId).orElseThrow();
                List<Notification> adminNotifs = notifyAdminsOfUnassignedTasks(conn, groupId, group.getName(), unassigned);
                return new Outcome("MEMBER_LEFT", allIds, cleanups, java.util.Map.of(), adminNotifs, unassigned, taskFiringIds);
            });

            if (!outcome.adminTaskNotifs().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.adminTaskNotifs());
            }
            realtimePublisher.onGroupChanged(outcome.eventType(), groupId, outcome.notifyUserIds());
            for (var e : outcome.dismissedOnDelete().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), "CANCELLED", null, e.getValue());
            }
            Set<Long> remainingIds = new LinkedHashSet<>(outcome.notifyUserIds());
            remainingIds.remove(actorId);
            for (AlarmCleanup c : outcome.alarmCleanups()) {
                realtimePublisher.onAlarmDismissed(c.firingId(), "SUPERSEDED", null, Set.of(actorId));
                if (!remainingIds.isEmpty()) {
                    realtimePublisher.onAlarmStateChanged(
                            c.firingId(), c.eventId(), c.occurrenceStart(), c.roster(), remainingIds);
                }
            }
            for (Long tfid : outcome.supersededTaskFiringIds()) {
                realtimePublisher.onTaskAlarmDismissed(tfid, "SUPERSEDED", null, Set.of(actorId));
            }
            if (!remainingIds.isEmpty()) {
                for (TaskDao.UnassignedTaskInfo info : outcome.unassignedTasks()) {
                    realtimePublisher.onTaskChanged("UPDATED", null, info.taskId(), groupId, null, remainingIds);
                }
            }
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi rời nhóm", e);
        }
    }

    private List<Notification> notifyAdminsOfUnassignedTasks(
            Connection conn,
            Long groupId,
            String groupName,
            List<TaskDao.UnassignedTaskInfo> unassigned) throws SQLException {
        if (unassigned == null || unassigned.isEmpty()) {
            return List.of();
        }
        List<GroupMember> remaining = groupDao.findMembers(conn, groupId);
        List<Notification> notifs = new java.util.ArrayList<>();
        String msg = String.format(
                "%d công việc đang mở trong nhóm \"%s\" đã chuyển về Chưa phân công do thành viên rời nhóm.",
                unassigned.size(), groupName);
        for (GroupMember m : remaining) {
            if (m.getRoleCode() == GroupRoleCode.OWNER || m.getRoleCode() == GroupRoleCode.ADMIN) {
                notifs.add(notificationDao.insert(conn, new Notification(
                        m.getUserId(), null, null, unassigned.get(0).taskId(),
                        NotificationType.TASK_UNASSIGNED,
                        "Công việc cần phân công lại",
                        msg)));
            }
        }
        return notifs;
    }

    private List<AlarmCleanup> collectAlarmCleanups(Connection conn, Long groupId, Long userId) throws SQLException {
        List<Long> firingIds = alarmFiringDao.supersedeUserActiveAlarmsInGroup(conn, groupId, userId);
        if (firingIds.isEmpty()) {
            return List.of();
        }
        List<AlarmCleanup> out = new java.util.ArrayList<>(firingIds.size());
        for (Long fid : firingIds) {
            AlarmFiring af = alarmFiringDao.findFiringWithEvent(conn, fid).orElse(null);
            List<AlarmRecipientState> roster = alarmFiringDao.findRosterByFiringId(conn, fid);
            if (sessionRegistry != null && !roster.isEmpty()) {
                Set<Long> onlineIds = sessionRegistry.getOnlineUserIds(
                        roster.stream().map(AlarmRecipientState::getUserId).toList());
                for (AlarmRecipientState item : roster) {
                    item.setOnline(onlineIds.contains(item.getUserId()));
                }
            }
            out.add(new AlarmCleanup(
                    fid,
                    af != null ? af.getEventId() : null,
                    af != null ? af.getOccurrenceStart() : null,
                    roster));
        }
        return out;
    }

    public void transferOwnership(Long actorId, Long groupId, Long newOwnerId) {
        if (actorId.equals(newOwnerId)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Bạn đã là Chủ nhóm (OWNER) hiện tại");
        }
        try {
            record Outcome(Notification notif, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                permissionGuard.requireCanManageGroup(actor);
                groupDao.findMember(conn, groupId, newOwnerId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Người nhận quyền không phải thành viên nhóm"));

                groupDao.transferOwnership(conn, groupId, actorId, newOwnerId);

                Group group = groupDao.findById(conn, groupId).orElseThrow();
                String msg = String.format("Bạn đã được chuyển nhượng quyền Chủ nhóm (OWNER) của nhóm \"%s\".",
                        group.getName());
                Notification notif = notificationDao.insert(conn, new Notification(
                        newOwnerId, null, null, NotificationType.ROLE_CHANGED,
                        "Nhận quyền Chủ nhóm", msg));
                return new Outcome(notif, collectMemberIds(conn, groupId));
            });

            realtimePublisher.onNotificationsCreated(List.of(outcome.notif()));
            realtimePublisher.onGroupChanged("OWNERSHIP_TRANSFERRED", groupId, outcome.memberIds());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi chuyển nhượng quyền Chủ nhóm", e);
        }
    }

    private Set<Long> collectMemberIds(Connection conn, Long groupId) throws SQLException {
        return groupDao.findMembers(conn, groupId).stream()
                .map(GroupMember::getUserId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
