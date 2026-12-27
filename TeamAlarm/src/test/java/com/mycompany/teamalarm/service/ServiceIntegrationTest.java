package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventParticipant;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupInvitation;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.security.TokenManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử tích hợp JUnit 5 cho toàn bộ tầng Service Giai đoạn 3 trên group_scheduler_db.
 * Mọi user test dùng tiền tố "svc_test_" và được dọn sạch tuyệt đối trong @AfterEach.
 */
class ServiceIntegrationTest {

    private static DatabaseManager db;
    private static UserDao userDao;

    private RecordingRealtimePublisher publisher;
    private AuthService authService;
    private GroupService groupService;
    private EventService eventService;
    private NotificationService notificationService;

    static final class RecordingRealtimePublisher implements RealtimePublisher {
        final List<Notification> notifications = new ArrayList<>();
        final List<String> eventChanges = new ArrayList<>();
        final List<String> groupChanges = new ArrayList<>();

        void clear() {
            notifications.clear();
            eventChanges.clear();
            groupChanges.clear();
        }

        @Override
        public void onNotificationsCreated(List<Notification> created) {
            notifications.addAll(created);
        }

        @Override
        public void onEventChanged(String changeType, Event event, Set<Long> targetUserIds) {
            eventChanges.add(changeType + ":" + event.getId());
        }

        @Override
        public void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds) {
            groupChanges.add(changeType + ":" + groupId);
        }
    }

    @BeforeAll
    static void initDb() throws SQLException {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);
        userDao = new UserDao(db);
    }

    @BeforeEach
    void setupServices() {
        GroupRoleDao roleDao = new GroupRoleDao(db);
        GroupDao groupDao = new GroupDao(db);
        GroupInvitationDao invitationDao = new GroupInvitationDao(db);
        EventDao eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tokenManager = new TokenManager(
                db.getConfig().getAuthTokenSecret(),
                db.getConfig().getAuthTokenTtlHours());
        publisher = new RecordingRealtimePublisher();

        authService = new AuthService(db, userDao, tokenManager, guard);
        groupService = new GroupService(db, userDao, roleDao, groupDao, invitationDao, participantDao, notificationDao, guard, publisher);
        eventService = new EventService(db, eventDao, participantDao, reminderDao, groupDao, notificationDao, guard, publisher);
        notificationService = new NotificationService(notificationDao);
    }

    @AfterEach
    void cleanupTestRecords() throws SQLException {
        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM events
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'svc_test_%')
                           OR group_id IN (SELECT id FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'svc_test_%'))
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM groups
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'svc_test_%')
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'svc_test_%'")) {
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    @Test
    void testAuthRegisterLoginTokenAndRevocation() throws SQLException {
        // 1. Đăng ký tài khoản mới -> mặc định ACTIVE ngay
        AuthService.AuthResult reg = authService.register(
                "svc_test_auth1", "svc_test_auth1@local.dev", "Secret123", "Người Dùng Auth");
        assertEquals(UserStatus.ACTIVE, reg.user().getStatus());
        assertEquals(reg.user().getId(), authService.authenticateToken(reg.token()).getId());

        // 2. Đăng nhập bằng email
        AuthService.AuthResult login = authService.login("svc_test_auth1@local.dev", "Secret123");
        assertEquals(reg.user().getId(), login.user().getId());

        // 3. Trùng username/email -> DUPLICATE_CONFLICT
        ServiceException dupEx = assertThrows(ServiceException.class, () ->
                authService.register("svc_test_auth1", "other_svc@local.dev", "Secret123", "Trùng"));
        assertEquals(ErrorCode.DUPLICATE_CONFLICT, dupEx.getCode());

        // 4. Đổi mật khẩu -> token cũ lập tức vô hiệu (UNAUTHORIZED), token mới dùng được
        AuthService.AuthResult changed = authService.changePassword(reg.user().getId(), "Secret123", "NewSecret456");
        ServiceException revokedEx = assertThrows(ServiceException.class, () ->
                authService.authenticateToken(reg.token()));
        assertEquals(ErrorCode.UNAUTHORIZED, revokedEx.getCode());
        assertEquals(reg.user().getId(), authService.authenticateToken(changed.token()).getId());

        // 5. SUPER_ADMIN ('alice') khóa tài khoản -> token bị ACCOUNT_LOCKED; không được tự khóa mình
        User superAdmin = userDao.findByUsername("alice").orElseThrow();
        ServiceException selfLockEx = assertThrows(ServiceException.class, () ->
                authService.setUserStatusByAdmin(superAdmin.getId(), superAdmin.getId(), UserStatus.LOCKED));
        assertEquals(ErrorCode.VALIDATION_ERROR, selfLockEx.getCode());

        authService.setUserStatusByAdmin(superAdmin.getId(), reg.user().getId(), UserStatus.LOCKED);
        ServiceException lockedEx = assertThrows(ServiceException.class, () ->
                authService.authenticateToken(changed.token()));
        assertEquals(ErrorCode.ACCOUNT_LOCKED, lockedEx.getCode());
    }

    @Test
    void testGroupPermissionHierarchyLeaveAndFutureEventSync() {
        User owner = authService.register("svc_test_owner", "svc_test_owner@local.dev", "123456", "Chủ Nhóm").user();
        User admin1 = authService.register("svc_test_admin1", "svc_test_admin1@local.dev", "123456", "Phó Nhóm 1").user();
        User admin2 = authService.register("svc_test_admin2", "svc_test_admin2@local.dev", "123456", "Phó Nhóm 2").user();
        User editor = authService.register("svc_test_editor", "svc_test_editor@local.dev", "123456", "Biên Tập").user();
        User newcomer = authService.register("svc_test_new", "svc_test_new@local.dev", "123456", "Người Mới").user();

        Group group = groupService.createGroup(owner.getId(), "Nhóm Phân Quyền Test", "Mô tả");

        // OWNER mời ADMIN1, ADMIN2, EDITOR
        GroupInvitation invA1 = groupService.inviteMember(owner.getId(), group.getId(), admin1.getUsername(), GroupRoleCode.ADMIN);
        GroupInvitation invA2 = groupService.inviteMember(owner.getId(), group.getId(), admin2.getUsername(), GroupRoleCode.ADMIN);
        GroupInvitation invEd = groupService.inviteMember(owner.getId(), group.getId(), editor.getUsername(), GroupRoleCode.EDITOR);
        groupService.acceptInvitation(admin1.getId(), invA1.getId());
        groupService.acceptInvitation(admin2.getId(), invA2.getId());
        groupService.acceptInvitation(editor.getId(), invEd.getId());

        // ADMIN không được mời ADMIN khác, không được đổi quyền hoặc xóa ADMIN cùng cấp
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                groupService.inviteMember(admin1.getId(), group.getId(), newcomer.getUsername(), GroupRoleCode.ADMIN)).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                groupService.changeMemberRole(admin1.getId(), group.getId(), admin2.getId(), GroupRoleCode.EDITOR)).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                groupService.removeMember(admin1.getId(), group.getId(), admin2.getId())).getCode());

        // OWNER không được rời nhóm khi còn thành viên khác
        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(ServiceException.class, () ->
                groupService.leaveGroup(owner.getId(), group.getId())).getCode());

        // Tạo 1 lịch nhóm tương lai trước khi newcomer gia nhập
        OffsetDateTime start = OffsetDateTime.now().plusHours(4);
        Event futureEvent = eventService.createEvent(owner.getId(), new EventService.CreateEventRequest(
                group.getId(), "Họp Tương Lai", "Sync", "Phòng A", null, start, start.plusHours(1), null));

        // Newcomer chấp nhận lời mời -> tự động có mặt PENDING trong futureEvent!
        GroupInvitation invNew = groupService.inviteMember(admin1.getId(), group.getId(), newcomer.getUsername(), GroupRoleCode.VIEWER);
        groupService.acceptInvitation(newcomer.getId(), invNew.getId());

        List<EventParticipant> afterJoin = eventService.getEventDetail(owner.getId(), futureEvent.getId()).getParticipants();
        assertTrue(afterJoin.stream().anyMatch(p -> p.getUserId().equals(newcomer.getId()) && p.getRsvpStatus() == RsvpStatus.PENDING));

        // Newcomer rời nhóm -> tự động bị gỡ khỏi futureEvent!
        groupService.leaveGroup(newcomer.getId(), group.getId());
        List<EventParticipant> afterLeave = eventService.getEventDetail(owner.getId(), futureEvent.getId()).getParticipants();
        assertFalse(afterLeave.stream().anyMatch(p -> p.getUserId().equals(newcomer.getId())));

        // Chuyển quyền OWNER sang admin1 -> owner cũ tự động xuống ADMIN
        groupService.transferOwnership(owner.getId(), group.getId(), admin1.getId());
        List<GroupMember> members = groupService.getGroupMembers(admin1.getId(), group.getId());
        assertEquals(GroupRoleCode.OWNER, members.stream().filter(m -> m.getUserId().equals(admin1.getId())).findFirst().orElseThrow().getRoleCode());
        assertEquals(GroupRoleCode.ADMIN, members.stream().filter(m -> m.getUserId().equals(owner.getId())).findFirst().orElseThrow().getRoleCode());
    }

    @Test
    void testEventPermissionsRemindersEdgeCasesOptimisticLockAndNotifications() {
        User owner = authService.register("svc_test_eo", "svc_test_eo@local.dev", "123456", "Owner Event").user();
        User editor = authService.register("svc_test_ee", "svc_test_ee@local.dev", "123456", "Editor Event").user();
        User viewer = authService.register("svc_test_ev", "svc_test_ev@local.dev", "123456", "Viewer Event").user();

        Group group = groupService.createGroup(owner.getId(), "Nhóm Test Lịch Service", "Mô tả");
        groupService.acceptInvitation(editor.getId(),
                groupService.inviteMember(owner.getId(), group.getId(), editor.getUsername(), GroupRoleCode.EDITOR).getId());
        groupService.acceptInvitation(viewer.getId(),
                groupService.inviteMember(owner.getId(), group.getId(), viewer.getUsername(), GroupRoleCode.VIEWER).getId());
        publisher.clear();

        // 1. VIEWER bị chặn tạo lịch nhóm
        OffsetDateTime soon = OffsetDateTime.now().plusMinutes(5);
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                eventService.createEvent(viewer.getId(), new EventService.CreateEventRequest(
                        group.getId(), "Lịch Viewer", null, null, null, soon, soon.plusHours(1), null))).getCode());

        // 2. Tạo lịch sát giờ với reminders = null -> tự sinh mặc định 15 phút WEBSOCKET, nhưng remind_at <= NOW() nên tự CANCELLED!
        Event nearEvent = eventService.createEvent(owner.getId(), new EventService.CreateEventRequest(
                group.getId(), "Họp Gấp", "Nội dung", "Meet", "#EF4444", soon, soon.plusMinutes(30), null));
        assertEquals(1, nearEvent.getReminders().size());
        assertEquals(15, nearEvent.getReminders().get(0).getRemindBeforeMinutes());
        assertEquals(ReminderChannel.WEBSOCKET, nearEvent.getReminders().get(0).getChannel());
        assertEquals(ReminderStatus.CANCELLED, nearEvent.getReminders().get(0).getStatus());

        // Kiểm tra Notification EVENT_CREATED đã tạo cho editor & viewer (KHÔNG tạo cho chính owner)
        assertEquals(2, notificationService.getUndelivered(editor.getId()).size()); // 1 invite + 1 event_created
        assertTrue(notificationService.getRecent(editor.getId(), 10, false).stream()
                .anyMatch(n -> n.getType() == NotificationType.EVENT_CREATED));
        assertFalse(notificationService.getRecent(owner.getId(), 10, false).stream()
                .anyMatch(n -> n.getType() == NotificationType.EVENT_CREATED));
        assertTrue(publisher.eventChanges.contains("CREATED:" + nearEvent.getId()));

        // 3. Tạo lịch tương lai với reminders = [] -> 0 nhắc nhở
        OffsetDateTime later = OffsetDateTime.now().plusHours(3);
        Event noRemEvent = eventService.createEvent(editor.getId(), new EventService.CreateEventRequest(
                group.getId(), "Lịch Không Nhắc", null, null, null, later, later.plusHours(1), List.of()));
        assertTrue(noRemEvent.getReminders().isEmpty());

        // 4. EDITOR bị chặn sửa lịch do OWNER tạo
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                eventService.updateEvent(editor.getId(), new EventService.UpdateEventRequest(
                        nearEvent.getId(), nearEvent.getVersion(), "Cố Sửa", null, null, null,
                        soon, soon.plusMinutes(30), null, null))).getCode());

        // 5. Dời lịch có nhắc nhở PENDING về sát 5 phút nữa -> remind_at mới <= NOW() phải tự chuyển sang CANCELLED (điểm biên #1)!
        Event futureWithRem = eventService.createEvent(owner.getId(), new EventService.CreateEventRequest(
                group.getId(), "Lịch Dời Sát Giờ", null, null, null, later, later.plusHours(1), null));
        assertEquals(ReminderStatus.PENDING, futureWithRem.getReminders().get(0).getStatus());

        Event movedNear = eventService.updateEvent(owner.getId(), new EventService.UpdateEventRequest(
                futureWithRem.getId(), futureWithRem.getVersion(), "Lịch Dời Sát Giờ", null, null, null,
                OffsetDateTime.now().plusMinutes(5), OffsetDateTime.now().plusMinutes(35), null, null));
        assertEquals(2L, movedNear.getVersion());
        assertEquals(ReminderStatus.CANCELLED, movedNear.getReminders().get(0).getStatus());

        // 6. Kiểm tra Optimistic Locking (VERSION_CONFLICT) khi gửi version cũ = 1
        ServiceException conflictEx = assertThrows(ServiceException.class, () ->
                eventService.updateEvent(owner.getId(), new EventService.UpdateEventRequest(
                        movedNear.getId(), 1L, "Bản Cũ", null, null, null,
                        later, later.plusHours(1), null, null)));
        assertEquals(ErrorCode.VERSION_CONFLICT, conflictEx.getCode());
        assertEquals(2L, conflictEx.getDetails().get("actualVersion"));

        // 7. Chặn xóa cứng lịch nhóm khi chưa hủy mềm; OWNER hủy mềm xong thì được phép xóa cứng
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                eventService.hardDeleteEvent(owner.getId(), movedNear.getId())).getCode());
        Event cancelled = eventService.cancelEvent(owner.getId(), movedNear.getId(), movedNear.getVersion());
        assertEquals(EventStatus.CANCELLED, cancelled.getStatus());
        eventService.hardDeleteEvent(owner.getId(), cancelled.getId());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () ->
                eventService.getEventDetail(owner.getId(), cancelled.getId())).getCode());
    }

    @Test
    void testPersonalEventIsolationAndSuperAdminBoundary() throws SQLException {
        User regular = authService.register("svc_test_reg", "svc_test_reg@local.dev", "123456", "User Thường").user();
        User superAdmin = userDao.findByUsername("alice").orElseThrow();

        OffsetDateTime start = OffsetDateTime.now().plusHours(2);
        Event personal = eventService.createEvent(regular.getId(), new EventService.CreateEventRequest(
                null, "Lịch Cá Nhân Bí Mật", "Riêng tư", null, null, start, start.plusHours(1), null));
        Group privateGroup = groupService.createGroup(regular.getId(), "Nhóm Riêng Của Regular", "Không có alice");
        Event privateGroupEvent = eventService.createEvent(regular.getId(), new EventService.CreateEventRequest(
                privateGroup.getId(), "Lịch Nhóm Riêng", null, null, null, start, start.plusHours(1), null));

        // Kể cả SUPER_ADMIN ('alice') cũng bị FORBIDDEN nếu không phải chủ sở hữu / thành viên nhóm
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                eventService.getEventDetail(superAdmin.getId(), personal.getId())).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                eventService.getEventDetail(superAdmin.getId(), privateGroupEvent.getId())).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(ServiceException.class, () ->
                groupService.getGroupDetail(superAdmin.getId(), privateGroup.getId())).getCode());

        // Chủ sở hữu được phép xóa cứng trực tiếp lịch cá nhân mà không cần hủy mềm trước
        eventService.hardDeleteEvent(regular.getId(), personal.getId());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () ->
                eventService.getEventDetail(regular.getId(), personal.getId())).getCode());
    }
}
