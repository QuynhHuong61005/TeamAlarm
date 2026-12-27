package com.mycompany.teamalarm.service;

import static org.junit.jupiter.api.Assertions.*;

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
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupInvitation;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.recurrence.RecurrenceEditScope;
import com.mycompany.teamalarm.scheduler.ReminderScheduler;
import com.mycompany.teamalarm.security.TokenManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Kiểm thử tích hợp cho Lịch lặp lại (Virtual Expansion + Exception Rows + Reminder roll-forward)
 * và Kiểm tra trùng lịch / Free-Busy nhóm (bảo mật riêng tư, DECLINED, TENTATIVE).
 */
class RecurrenceAndFreeBusyIntegrationTest {

    private static final String PREFIX = "rec_fb_test_";
    private static DatabaseManager db;

    private AuthService authService;
    private GroupService groupService;
    private EventService eventService;
    private FreeBusyService freeBusyService;
    private EventDao eventDao;
    private EventReminderDao reminderDao;
    private ReminderScheduler scheduler;

    @BeforeAll
    static void initDb() throws SQLException {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);
    }

    @BeforeEach
    void setup() throws SQLException {
        cleanup();
        UserDao userDao = new UserDao(db);
        GroupRoleDao roleDao = new GroupRoleDao(db);
        GroupDao groupDao = new GroupDao(db);
        GroupInvitationDao invitationDao = new GroupInvitationDao(db);
        eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);
        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tm = new TokenManager(
                db.getConfig().getAuthTokenSecret(), db.getConfig().getAuthTokenTtlHours());

        authService = new AuthService(db, userDao, tm, guard);
        groupService = new GroupService(db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, NoOpRealtimePublisher.INSTANCE);
        eventService = new EventService(db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, NoOpRealtimePublisher.INSTANCE);
        freeBusyService = new FreeBusyService(db, eventService, groupDao, userDao, guard);
        scheduler = new ReminderScheduler(db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                NoOpRealtimePublisher.INSTANCE, null, 60, 20, 60);
    }

    @AfterEach
    void cleanup() throws SQLException {
        try (Connection conn = db.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM events WHERE created_by IN (SELECT id FROM users WHERE username LIKE ?)")) {
                ps.setString(1, PREFIX + "%");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE ?)")) {
                ps.setString(1, PREFIX + "%");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE ?")) {
                ps.setString(1, PREFIX + "%");
                ps.executeUpdate();
            }
        }
    }

    private User registerUser(String suffix) {
        String u = PREFIX + suffix;
        return authService.register(u, u + "@test.local", "Password@123", "User " + suffix).user();
    }

    @Test
    void recurringExpansionAndThreeEditScopes() throws SQLException {
        User alice = registerUser("alice");
        OffsetDateTime start = OffsetDateTime.now().plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0);
        OffsetDateTime end = start.plusHours(1);

        Event master = eventService.createEvent(alice.getId(), new EventService.CreateEventRequest(
                null, "Standup hàng ngày", null, "Online", "#2563EB",
                start, end, List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)),
                "FREQ=DAILY;COUNT=5", "Asia/Ho_Chi_Minh"));

        OffsetDateTime from = start.minusHours(1);
        OffsetDateTime to = start.plusDays(10);
        List<Event> expanded = eventService.getUnifiedCalendar(alice.getId(), from, to, false);
        assertEquals(5, expanded.size());
        assertTrue(expanded.get(0).isVirtualOccurrence());
        assertEquals(master.getId(), expanded.get(0).getSeriesMasterId());

        // 1. THIS: sửa buổi thứ 2 đổi tiêu đề & giờ
        OffsetDateTime day2 = start.plusDays(1);
        Event exc = eventService.updateEvent(alice.getId(), new EventService.UpdateEventRequest(
                master.getId(), master.getVersion(),
                "Standup đặc biệt", null, "Phòng A", "#10B981",
                day2.plusHours(2), day2.plusHours(3), EventStatus.SCHEDULED, null,
                null, null, RecurrenceEditScope.THIS, day2));
        assertEquals(master.getId(), exc.getParentEventId());

        List<Event> afterThis = eventService.getUnifiedCalendar(alice.getId(), from, to, false);
        assertEquals(5, afterThis.size());
        assertTrue(afterThis.stream().anyMatch(e -> "Standup đặc biệt".equals(e.getTitle())));
        assertFalse(afterThis.stream().anyMatch(e -> e.getStartTime().isEqual(day2)));

        // 2. THIS (cancel): hủy buổi thứ 3
        OffsetDateTime day3 = start.plusDays(2);
        eventService.cancelEvent(alice.getId(), master.getId(), master.getVersion(), RecurrenceEditScope.THIS, day3);
        List<Event> afterCancelOne = eventService.getUnifiedCalendar(alice.getId(), from, to, false);
        assertEquals(4, afterCancelOne.size());

        // 3. THIS_AND_FOLLOWING: tách chuỗi từ buổi thứ 4
        OffsetDateTime day4 = start.plusDays(3);
        Event splitMaster = eventService.updateEvent(alice.getId(), new EventService.UpdateEventRequest(
                master.getId(), master.getVersion(),
                "Standup mới", null, "Phòng B", "#7C3AED",
                day4.plusHours(1), day4.plusHours(2), EventStatus.SCHEDULED, null,
                null, null, RecurrenceEditScope.THIS_AND_FOLLOWING, day4));
        assertNotEquals(master.getId(), splitMaster.getId());
        assertNotNull(splitMaster.getRecurrenceRule());
        assertTrue(splitMaster.getRecurrenceRule().contains("COUNT=2"));

        List<Event> afterSplit = eventService.getUnifiedCalendar(alice.getId(), from, to, false);
        assertEquals(4, afterSplit.size());
        assertEquals(2, afterSplit.stream().filter(e -> "Standup mới".equals(e.getTitle())).count());

        // Auto-complete must NOT mark future/active recurring master as COMPLETED
        int completed = eventDao.completeExpiredEvents().size();
        assertEquals(0, completed);
    }

    @Test
    void recurringReminderRollsForwardInScheduler() throws SQLException {
        User alice = registerUser("rem");
        OffsetDateTime start = OffsetDateTime.now().plusHours(1).withSecond(0).withNano(0);
        Event master = eventService.createEvent(alice.getId(), new EventService.CreateEventRequest(
                null, "Nhắc lặp", null, null, "#2563EB",
                start, start.plusHours(1),
                List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)),
                "FREQ=DAILY;COUNT=3", "Asia/Ho_Chi_Minh"));

        List<EventReminder> rems = reminderDao.findByEventId(master.getId());
        assertEquals(1, rems.size());
        EventReminder firstRem = rems.get(0);
        assertEquals(ReminderStatus.PENDING, firstRem.getStatus());

        // Force remind_at to NOW() - 10s so scheduler claims it immediately
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE event_reminders SET remind_at = ? WHERE id = ?")) {
            ps.setObject(1, start.minusMinutes(15));
            ps.setLong(2, firstRem.getId());
            ps.executeUpdate();
        }
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE events SET start_time = ?, end_time = ? WHERE id = ?")) {
            OffsetDateTime pastStart = OffsetDateTime.now().minusMinutes(1);
            ps.setObject(1, pastStart);
            ps.setObject(2, pastStart.plusHours(1));
            ps.setLong(3, master.getId());
            ps.executeUpdate();
        }
        // Recompute remind_at to due time for occurrence #0
        OffsetDateTime dueStart;
        try (Connection conn = db.getConnection()) {
            dueStart = eventDao.findById(conn, master.getId(), alice.getId()).orElseThrow().getStartTime();
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE event_reminders SET remind_at = ? WHERE id = ?")) {
                ps.setObject(1, dueStart.minusMinutes(15));
                ps.setLong(2, firstRem.getId());
                ps.executeUpdate();
            }
        }

        int claimed = scheduler.runReminderScanCycle();
        assertEquals(1, claimed);

        // Same row must be rolled forward to PENDING for occurrence #1 (next day)
        List<EventReminder> after = reminderDao.findByEventId(master.getId());
        assertEquals(1, after.size());
        assertEquals(ReminderStatus.PENDING, after.get(0).getStatus());
        assertNull(after.get(0).getSentAt());
        assertTrue(after.get(0).getRemindAt().isAfter(OffsetDateTime.now()));
    }

    @Test
    void conflictDetectionMasksPrivacyRespectsDeclinedAndSuggestsFreeSlots() {
        User alice = registerUser("fb_a");
        User bob = registerUser("fb_b");

        Group group = groupService.createGroup(alice.getId(), PREFIX + "group", "Demo Free/Busy");
        GroupInvitation inv = groupService.inviteMember(alice.getId(), group.getId(), bob.getUsername(), GroupRoleCode.EDITOR);
        groupService.acceptInvitation(bob.getId(), inv.getId());

        OffsetDateTime baseDay = OffsetDateTime.now().plusDays(2).withHour(0).withMinute(0).withSecond(0).withNano(0);
        OffsetDateTime bobPersonalStart = baseDay.withHour(9);
        OffsetDateTime bobPersonalEnd = baseDay.withHour(11);

        // Bob has a private personal event 09:00-11:00
        eventService.createEvent(bob.getId(), new EventService.CreateEventRequest(
                null, "Khám bệnh bí mật", null, null, "#EF4444",
                bobPersonalStart, bobPersonalEnd, List.of()));

        // Group event 11:00-12:00 that Bob DECLINED (should count as FREE for Bob)
        Event groupDeclined = eventService.createEvent(alice.getId(), new EventService.CreateEventRequest(
                group.getId(), "Họp Bob từ chối", null, null, "#2563EB",
                baseDay.withHour(11), baseDay.withHour(12), List.of()));
        eventService.respondRsvp(bob.getId(), groupDeclined.getId(), RsvpStatus.DECLINED);
        eventService.respondRsvp(alice.getId(), groupDeclined.getId(), RsvpStatus.DECLINED);

        // Alice checks conflict for 09:30-10:30 in group -> sees Bob busy MASKED as "Bận"
        FreeBusyService.ConflictCheckResult check = freeBusyService.checkConflicts(
                alice.getId(), group.getId(),
                baseDay.withHour(9).withMinute(30), baseDay.withHour(10).withMinute(30),
                null, null);
        assertTrue(check.hasConflicts());
        assertEquals(1, check.hardConflictCount());
        assertEquals(1, check.memberConflicts().size());
        FreeBusyAnalyzer.BusyBlock maskedBlock = check.memberConflicts().get(0).conflicts().get(0);
        assertTrue(maskedBlock.privateEvent());
        assertEquals("Bận", maskedBlock.title());
        assertNull(maskedBlock.eventId());

        // Check Free/Busy timeline 07:00-14:00 -> 11:00-12:00 must be FREE for both since both DECLINED
        FreeBusyService.GroupFreeBusyResult fb = freeBusyService.getGroupFreeBusy(
                alice.getId(), group.getId(),
                baseDay.withHour(7), baseDay.withHour(14),
                60, 7, 14, "Asia/Ho_Chi_Minh", null, null);
        assertEquals(2, fb.members().size());
        assertFalse(fb.suggestions().isEmpty());
        assertTrue(fb.suggestions().stream().anyMatch(s -> s.allFree()));
        // Verify Bob's secret event title never leaked
        boolean leaked = fb.members().stream()
                .flatMap(m -> m.blocks().stream())
                .anyMatch(b -> "Khám bệnh bí mật".equals(b.title()));
        assertFalse(leaked);
    }
}
