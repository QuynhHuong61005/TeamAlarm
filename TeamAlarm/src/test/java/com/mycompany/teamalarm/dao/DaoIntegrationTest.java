package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupInvitation;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRole;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.InvitationStatus;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.util.JsonUtil;
import com.mycompany.teamalarm.util.PasswordUtil;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bộ kiểm thử tích hợp JUnit 5 cho toàn bộ tầng Model, JsonUtil và 8 DAO trên group_scheduler_db.
 * Mỗi test chạy trong một Transaction riêng và tự động ROLLBACK ở @AfterEach để giữ sạch dữ liệu gốc.
 */
class DaoIntegrationTest {

    private static DatabaseManager db;

    private Connection conn;
    private UserDao userDao;
    private GroupRoleDao roleDao;
    private GroupDao groupDao;
    private GroupInvitationDao invitationDao;
    private EventDao eventDao;
    private EventParticipantDao participantDao;
    private EventReminderDao reminderDao;
    private NotificationDao notificationDao;

    @BeforeAll
    static void initSchemaIfNeeded() throws SQLException {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);
    }

    @BeforeEach
    void openRollbackTransaction() throws SQLException {
        conn = db.getConnection();
        conn.setAutoCommit(false);

        userDao = new UserDao(db);
        roleDao = new GroupRoleDao(db);
        groupDao = new GroupDao(db);
        invitationDao = new GroupInvitationDao(db);
        eventDao = new EventDao(db);
        participantDao = new EventParticipantDao(db);
        reminderDao = new EventReminderDao(db);
        notificationDao = new NotificationDao(db);
    }

    @AfterEach
    void rollbackAndClose() throws SQLException {
        if (conn != null) {
            try {
                conn.rollback();
            } finally {
                conn.setAutoCommit(true);
                conn.close();
            }
        }
    }

    @Test
    void testUserDaoAndJsonPasswordProtection() throws SQLException {
        User u = new User("test_member_01", "tm01@teamalarm.local", PasswordUtil.hash("Pass@123"), "Thành Viên Test");
        User saved = userDao.insert(conn, u);

        assertNotNull(saved.getId());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertTrue(PasswordUtil.verify("Pass@123", saved.getPasswordHash()));

        // Kiểm tra JsonUtil serialize OffsetDateTime chuẩn ISO-8601 nhưng TUYỆT ĐỐI ẩn passwordHash
        String json = JsonUtil.toJson(saved);
        assertTrue(json.contains("\"username\":\"test_member_01\""));
        assertTrue(json.contains("\"createdAt\":"));
        assertFalse(json.contains("passwordHash"));
        assertFalse(json.contains("$2a$"));

        User roundTrip = JsonUtil.fromJson(json, User.class);
        assertEquals(saved.getCreatedAt().toInstant(), roundTrip.getCreatedAt().toInstant());
        assertNull(roundTrip.getPasswordHash());

        assertTrue(userDao.findByUsername(conn, "TEST_MEMBER_01").isPresent());
        assertFalse(userDao.searchActiveUsers(conn, "Thành Viên", 5).isEmpty());
    }

    @Test
    void testGroupRolesInvitationAndOwnershipTransfer() throws SQLException {
        List<GroupRole> roles = roleDao.findAll(conn);
        assertEquals(4, roles.size());
        assertEquals(GroupRoleCode.OWNER, roles.get(0).getCode());
        assertEquals(GroupRoleCode.ADMIN, roles.get(1).getCode());
        assertEquals(GroupRoleCode.EDITOR, roles.get(2).getCode());
        assertEquals(GroupRoleCode.VIEWER, roles.get(3).getCode());

        User owner = userDao.insert(conn, new User("grp_owner_t", "go@teamalarm.local", PasswordUtil.hash("123456"), "Chủ Nhóm Test"));
        User invitee = userDao.insert(conn, new User("grp_inv_t", "gi@teamalarm.local", PasswordUtil.hash("123456"), "Người Được Mời"));

        Group group = groupDao.createGroupWithOwner(conn, new Group("Nhóm Kiểm Thử DAO", "Mô tả nhóm test", owner.getId()));
        assertNotNull(group.getId());

        // Kiểm tra người tạo tự động là OWNER với đầy đủ cờ quyền từ bảng group_roles
        GroupMember ownerMember = groupDao.findMember(conn, group.getId(), owner.getId()).orElseThrow();
        assertEquals(GroupRoleCode.OWNER, ownerMember.getRoleCode());
        assertTrue(ownerMember.isCanManageGroup());
        assertTrue(ownerMember.isCanEditAnyEvent());

        // Gửi lời mời và chấp nhận lời mời
        GroupInvitation inv = invitationDao.insert(conn,
                new GroupInvitation(group.getId(), owner.getId(), invitee.getId(), GroupRoleCode.EDITOR));
        assertEquals("Nhóm Kiểm Thử DAO", inv.getGroupName());
        assertEquals(InvitationStatus.PENDING, inv.getStatus());

        assertEquals(1, invitationDao.findPendingByInvitee(conn, invitee.getId()).size());
        assertTrue(invitationDao.acceptInvitation(conn, inv.getId(), invitee.getId()));

        GroupMember acceptedMember = groupDao.findMember(conn, group.getId(), invitee.getId()).orElseThrow();
        assertEquals(GroupRoleCode.EDITOR, acceptedMember.getRoleCode());
        assertTrue(acceptedMember.isCanCreateEvent());
        assertFalse(acceptedMember.isCanEditAnyEvent());

        // Chuyển quyền OWNER: chủ cũ phải tự động hạ xuống ADMIN, chủ mới lên OWNER
        groupDao.transferOwnership(conn, group.getId(), owner.getId(), invitee.getId());

        GroupMember formerOwner = groupDao.findMember(conn, group.getId(), owner.getId()).orElseThrow();
        GroupMember newOwner = groupDao.findMember(conn, group.getId(), invitee.getId()).orElseThrow();
        assertEquals(GroupRoleCode.ADMIN, formerOwner.getRoleCode());
        assertEquals(GroupRoleCode.OWNER, newOwner.getRoleCode());
    }

    @Test
    void testEventOptimisticLockingReminderRescheduleRsvpFilterAndCancel() throws SQLException {
        User u1 = userDao.insert(conn, new User("ev_u1", "ev1@teamalarm.local", PasswordUtil.hash("123456"), "User 1"));
        User u2 = userDao.insert(conn, new User("ev_u2", "ev2@teamalarm.local", PasswordUtil.hash("123456"), "User 2"));
        User u3 = userDao.insert(conn, new User("ev_u3", "ev3@teamalarm.local", PasswordUtil.hash("123456"), "User 3"));

        Group g = groupDao.createGroupWithOwner(conn, new Group("Nhóm Test Lịch", "Test", u1.getId()));
        groupDao.addMember(conn, g.getId(), u2.getId(), GroupRoleCode.EDITOR);
        groupDao.addMember(conn, g.getId(), u3.getId(), GroupRoleCode.VIEWER);

        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime beforeCreate = now.minusSeconds(2);

        // Tạo sự kiện bắt đầu sau 10 phút -> mốc nhắc trước 15 phút đã đến hạn ngay lập tức (remindAt = now - 5m <= NOW())
        Event ev = new Event();
        ev.setGroupId(g.getId());
        ev.setCreatedBy(u1.getId());
        ev.setTitle("Họp Kiểm Thử DAO");
        ev.setDescription("Nội dung họp");
        ev.setLocation("Phòng 301");
        ev.setStartTime(now.plusMinutes(10));
        ev.setEndTime(now.plusMinutes(70));

        Event created = eventDao.insert(conn, ev);
        assertEquals(1L, created.getVersion());
        assertFalse(created.isPersonal());

        // Đưa toàn bộ thành viên nhóm vào RSVP, sau đó u3 bấm DECLINED, u2 bấm TENTATIVE
        assertEquals(3, participantDao.addAllGroupMembersToEvent(conn, created.getId(), g.getId(), u1.getId()));
        assertTrue(participantDao.updateRsvp(conn, created.getId(), u2.getId(), RsvpStatus.TENTATIVE));
        assertTrue(participantDao.updateRsvp(conn, created.getId(), u3.getId(), RsvpStatus.DECLINED));

        Map<RsvpStatus, Integer> stats = participantDao.countRsvpStats(conn, created.getId());
        assertEquals(1, stats.get(RsvpStatus.ACCEPTED));
        assertEquals(1, stats.get(RsvpStatus.TENTATIVE));
        assertEquals(1, stats.get(RsvpStatus.DECLINED));

        // Danh sách nhận nhắc nhở phải gồm u1 (ACCEPTED) & u2 (TENTATIVE), và BỎ QUA u3 (DECLINED)
        Set<Long> recipientIds = participantDao.findReminderRecipients(conn, created.getId())
                .stream()
                .map(User::getId)
                .collect(Collectors.toSet());
        assertTrue(recipientIds.contains(u1.getId()));
        assertTrue(recipientIds.contains(u2.getId()));
        assertFalse(recipientIds.contains(u3.getId()));

        // Cài 1 mốc nhắc trước 15 phút (remind_at = now - 5 phút => đã đến hạn)
        reminderDao.replaceRemindersForEvent(conn, created.getId(), created.getStartTime(),
                List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.BOTH)));

        List<EventReminder> claimed = reminderDao.claimDueReminders(conn, 20);
        assertTrue(claimed.stream().anyMatch(r -> r.getEventId().equals(created.getId()) && r.getStatus() == ReminderStatus.SENT));

        // Dời lịch sang +2 tiếng nữa => version phải tăng lên 2, và mốc nhắc đã SENT phải tự động mở lại về PENDING!
        created.setTitle("Họp Kiểm Thử DAO (Đã Dời Giờ)");
        created.setStartTime(now.plusHours(2));
        created.setEndTime(now.plusHours(3));
        Event updated = eventDao.update(conn, created).orElseThrow();
        assertEquals(2L, updated.getVersion());

        List<EventReminder> rescheduledReminders = reminderDao.findByEventId(conn, updated.getId());
        assertEquals(1, rescheduledReminders.size());
        assertEquals(ReminderStatus.PENDING, rescheduledReminders.get(0).getStatus());
        assertNull(rescheduledReminders.get(0).getSentAt());

        // Thử sửa bằng version cũ (version = 1) => phải ném OptimisticLockException!
        Event staleCopy = new Event();
        staleCopy.setId(updated.getId());
        staleCopy.setCreatedBy(u1.getId());
        staleCopy.setTitle("Bản Ghi Cũ Ghi Đè");
        staleCopy.setStartTime(updated.getStartTime());
        staleCopy.setEndTime(updated.getEndTime());
        staleCopy.setVersion(1L);

        OptimisticLockException lockEx = assertThrows(OptimisticLockException.class, () -> eventDao.update(conn, staleCopy));
        assertEquals(1L, lockEx.getExpectedVersion());
        assertEquals(2L, lockEx.getActualVersion());

        // Kiểm tra truy vấn Lịch tổng hợp
        List<Event> unified = eventDao.findUnifiedCalendarForUser(
                conn, u2.getId(), now.minusHours(1), now.plusHours(5), false);
        assertTrue(unified.stream().anyMatch(e -> e.getId().equals(updated.getId()) && e.getCurrentUserRsvp() == RsvpStatus.TENTATIVE));

        // Hủy mềm sự kiện (Soft-cancel) => status = CANCELLED, version = 3, và nhắc nhở chuyển sang CANCELLED
        Event cancelled = eventDao.cancelEvent(conn, updated.getId(), 2L).orElseThrow();
        assertEquals(EventStatus.CANCELLED, cancelled.getStatus());
        assertEquals(3L, cancelled.getVersion());
        assertEquals(ReminderStatus.CANCELLED, reminderDao.findByEventId(conn, cancelled.getId()).get(0).getStatus());

        // Lịch tổng hợp (includeCancelled = false) không còn hiện lịch đã hủy, nhưng Delta Sync vẫn trả về để client xóa khỏi UI
        List<Event> activeOnly = eventDao.findUnifiedCalendarForUser(
                conn, u2.getId(), now.minusHours(1), now.plusHours(5), false);
        assertFalse(activeOnly.stream().anyMatch(e -> e.getId().equals(cancelled.getId())));

        List<Event> deltaChanges = eventDao.findVisibleUpdatedSince(conn, u2.getId(), beforeCreate);
        assertTrue(deltaChanges.stream().anyMatch(e -> e.getId().equals(cancelled.getId()) && e.getStatus() == EventStatus.CANCELLED));

        // Xóa cứng (Hard-delete)
        assertTrue(eventDao.hardDelete(conn, cancelled.getId()));
        assertTrue(eventDao.findById(conn, cancelled.getId(), u1.getId()).isEmpty());
    }

    @Test
    void testNotificationDeliveryAndReadLifecycle() throws SQLException {
        User u = userDao.insert(conn, new User("notif_u", "nu@teamalarm.local", PasswordUtil.hash("123456"), "User Thông Báo"));

        Notification n1 = new Notification(u.getId(), null, null, NotificationType.REMINDER, "Nhắc họp 1", "Còn 15 phút");
        Notification n2 = new Notification(u.getId(), null, null, NotificationType.GROUP_INVITE, "Lời mời nhóm", "Bạn được mời vào nhóm");

        List<Notification> saved = notificationDao.insertBatch(conn, List.of(n1, n2));
        assertEquals(2, saved.size());

        List<Notification> undelivered = notificationDao.findUndeliveredByUser(conn, u.getId());
        assertEquals(2, undelivered.size());
        assertEquals(2L, notificationDao.countUnread(conn, u.getId()));

        // Đánh dấu đã đẩy qua WebSocket (delivered = true), nhưng user chưa bấm đọc (read = false)
        int marked = notificationDao.markDeliveredBatch(conn, List.of(saved.get(0).getId(), saved.get(1).getId()));
        assertEquals(2, marked);
        assertTrue(notificationDao.findUndeliveredByUser(conn, u.getId()).isEmpty());
        assertEquals(2L, notificationDao.countUnread(conn, u.getId()));

        // Đọc từng thông báo và đọc tất cả
        assertTrue(notificationDao.markRead(conn, saved.get(0).getId(), u.getId()));
        assertEquals(1L, notificationDao.countUnread(conn, u.getId()));

        assertEquals(1, notificationDao.markAllRead(conn, u.getId()));
        assertEquals(0L, notificationDao.countUnread(conn, u.getId()));
    }
}
