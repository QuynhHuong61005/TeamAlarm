package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.config.DatabaseConfig;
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
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.util.PasswordUtil;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventSearchAndBootstrapIntegrationTest {

    private static DatabaseManager db;
    private static UserDao userDao;

    private AuthService authService;
    private GroupService groupService;
    private EventService eventService;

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
        TokenManager tm = new TokenManager("test-secret-for-search-bootstrap-2026-xyz", 24);

        authService = new AuthService(db, userDao, tm, guard);
        groupService = new GroupService(db, userDao, roleDao, groupDao, invitationDao,
                participantDao, notificationDao, guard, NoOpRealtimePublisher.INSTANCE);
        eventService = new EventService(db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, NoOpRealtimePublisher.INSTANCE);
    }

    @AfterEach
    void cleanup() throws SQLException {
        try (Connection conn = db.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM groups WHERE name LIKE 'search_boot_%'")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM events WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'search_boot_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'search_boot_%'")) {
                ps.executeUpdate();
            }
        }
    }

    @Test
    void searchEventsFindsByTitleLocationDescriptionAcrossMonthsAndEscapesWildcards() {
        User u1 = authService.register("search_boot_u1", "search_boot_u1@test.local", "123456", "Search User 1").user();
        User u2 = authService.register("search_boot_u2", "search_boot_u2@test.local", "123456", "Search User 2").user();
        User outsider = authService.register("search_boot_out", "search_boot_out@test.local", "123456", "Outsider").user();

        Group g = groupService.createGroup(u1.getId(), "search_boot_group", "Group");
        var inv = groupService.inviteMember(u1.getId(), g.getId(), u2.getUsername(), GroupRoleCode.EDITOR);
        groupService.acceptInvitation(u2.getId(), inv.getId());

        OffsetDateTime now = OffsetDateTime.now();

        // Personal event 4 months later matching title
        Event evPersonal = eventService.createEvent(u1.getId(), new EventService.CreateEventRequest(
                null, "Hội thảo 100% thực tế_v2", "Chi tiết riêng", "Online Zoom", "#2563EB",
                now.plusMonths(4), now.plusMonths(4).plusHours(1), List.of()));

        // Group event 2 months earlier matching location
        Event evGroupLoc = eventService.createEvent(u1.getId(), new EventService.CreateEventRequest(
                g.getId(), "Họp nhóm quý", "Agenda bình thường", "Phòng B204_VIP", "#10B981",
                now.minusMonths(2), now.minusMonths(2).plusHours(1), List.of()));

        // Group event matching description, then u2 declines RSVP
        Event evGroupDesc = eventService.createEvent(u1.getId(), new EventService.CreateEventRequest(
                g.getId(), "Review sprint", "Chốt kiến trúc microservices đặc biệt", "Tầng 5", "#7C3AED",
                now.plusDays(10), now.plusDays(10).plusHours(2), List.of()));
        eventService.respondRsvp(u2.getId(), evGroupDesc.getId(), RsvpStatus.DECLINED);

        // Cancelled group event
        Event evCancelled = eventService.createEvent(u1.getId(), new EventService.CreateEventRequest(
                g.getId(), "Họp đã hủy đặc biệt", "Không còn nữa", "Phòng B204_VIP", "#EF4444",
                now.plusDays(12), now.plusDays(12).plusHours(1), List.of()));
        eventService.cancelEvent(u1.getId(), evCancelled.getId(), evCancelled.getVersion());

        // Match title across months
        List<Event> byTitle = eventService.searchEvents(u1.getId(), "100%", null, null, false, 30);
        assertEquals(1, byTitle.size());
        assertEquals(evPersonal.getId(), byTitle.get(0).getId());

        // Wildcard '_' must NOT match arbitrary char (e.g. "B204XVIP" shouldn't match "B204_VIP")
        assertTrue(eventService.searchEvents(u1.getId(), "B204XVIP", null, null, false, 30).isEmpty());
        List<Event> byLoc = eventService.searchEvents(u1.getId(), "B204_VIP", null, null, false, 30);
        assertEquals(1, byLoc.size());
        assertEquals(evGroupLoc.getId(), byLoc.get(0).getId());

        // includeCancelled=true brings back cancelled event
        List<Event> withCancelled = eventService.searchEvents(u1.getId(), "B204_VIP", null, null, true, 30);
        Set<Long> idsWithCancelled = withCancelled.stream().map(Event::getId).collect(Collectors.toSet());
        assertEquals(Set.of(evGroupLoc.getId(), evCancelled.getId()), idsWithCancelled);

        // Match description + RSVP filter for u2
        List<Event> byDesc = eventService.searchEvents(u2.getId(), "microservices", g.getId(), RsvpStatus.DECLINED, false, 30);
        assertEquals(1, byDesc.size());
        assertEquals(evGroupDesc.getId(), byDesc.get(0).getId());

        // Outsider cannot see group or personal events
        assertTrue(eventService.searchEvents(outsider.getId(), "B204_VIP", null, null, true, 30).isEmpty());
        assertTrue(eventService.searchEvents(outsider.getId(), "microservices", null, null, true, 30).isEmpty());
    }

    @Test
    void bootstrapSuperAdminIsIdempotent() throws SQLException {
        // Temporarily ensure no SUPER_ADMIN conflicts for this test only if none exist,
        // otherwise assert idempotency returns false when a SUPER_ADMIN already exists.
        long existingAdmins;
        try (Connection conn = db.getConnection()) {
            existingAdmins = userDao.countBySystemRole(conn, SystemRole.SUPER_ADMIN);
        }

        DatabaseConfig cfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "ADMIN_USERNAME", "search_boot_admin",
                "ADMIN_EMAIL", "search_boot_admin@test.local",
                "ADMIN_PASSWORD", "Adm1nStr0ng!",
                "ADMIN_FULL_NAME", "Boot Admin"
        ));

        if (existingAdmins > 0) {
            // Already has a SUPER_ADMIN in the DB -> bootstrap must be a no-op
            boolean created = DatabaseInitializer.bootstrapSuperAdminIfConfigured(db, cfg);
            assertFalse(created);
        } else {
            boolean first = DatabaseInitializer.bootstrapSuperAdminIfConfigured(db, cfg);
            assertTrue(first);
            User admin = userDao.findByUsername("search_boot_admin").orElseThrow();
            assertEquals(SystemRole.SUPER_ADMIN, admin.getSystemRole());
            assertEquals(UserStatus.ACTIVE, admin.getStatus());
            assertTrue(PasswordUtil.verify("Adm1nStr0ng!", admin.getPasswordHash()));

            boolean second = DatabaseInitializer.bootstrapSuperAdminIfConfigured(db, cfg);
            assertFalse(second);
        }
    }
}
