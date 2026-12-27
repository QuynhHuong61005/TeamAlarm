package com.mycompany.teamalarm.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mycompany.teamalarm.dao.AlarmFiringDao;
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
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.scheduler.ReminderScheduler;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.web.TeamAlarmHttpServer;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end WebSocket + PostgreSQL + ReminderScheduler integration tests for Team Alarm:
 * Ack, multi-device dismiss, Server Snooze, Offline Catch-up, Recurring Isolation,
 * Multi-milestone superseding, RSVP Decline cleanup, and Event Cancel dismissal.
 */
class TeamAlarmIntegrationTest {

    private static DatabaseManager db;
    private static TeamAlarmHttpServer server;
    private static URI serverUri;
    private static ReminderScheduler scheduler;
    private static RecordingEmailSender emailSender;

    private final List<TestWsClient> openedClients = new ArrayList<>();

    static final class RecordingEmailSender implements EmailSender {
        record SentPing(AlarmFiring firing, User actor, User recipient) {}
        final List<SentPing> pings = new CopyOnWriteArrayList<>();

        void clear() {
            pings.clear();
        }

        @Override
        public void sendReminderAsync(com.mycompany.teamalarm.model.EventReminder reminder, List<User> recipients) {
        }

        @Override
        public void sendAlarmPingAsync(AlarmFiring firing, User actor, User recipient) {
            pings.add(new SentPing(firing, actor, recipient));
        }

        @Override
        public void shutdown() {
        }
    }

    static final class TestWsClient extends WebSocketClient {
        private final AtomicInteger seq = new AtomicInteger(1);
        private final BlockingQueue<JsonObject> responses = new LinkedBlockingQueue<>();
        private final BlockingQueue<JsonObject> pushes = new LinkedBlockingQueue<>();

        TestWsClient(URI uri) {
            super(uri);
        }

        @Override
        public void onOpen(ServerHandshake handshakedata) {}

        @Override
        public void onMessage(String message) {
            JsonObject obj = JsonParser.parseString(message).getAsJsonObject();
            String type = obj.has("type") ? obj.get("type").getAsString() : "";
            if ("PUSH".equals(type)) {
                pushes.offer(obj);
            } else {
                responses.offer(obj);
            }
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {}

        @Override
        public void onError(Exception ex) {}

        JsonObject request(String action, JsonObject payload) throws InterruptedException {
            String reqId = "ta-" + seq.getAndIncrement();
            JsonObject envelope = new JsonObject();
            envelope.addProperty("requestId", reqId);
            envelope.addProperty("action", action);
            envelope.add("payload", payload != null ? payload : new JsonObject());
            send(envelope.toString());

            long deadline = System.currentTimeMillis() + 5000;
            List<JsonObject> others = new ArrayList<>();
            try {
                while (System.currentTimeMillis() < deadline) {
                    long remain = Math.max(50, deadline - System.currentTimeMillis());
                    JsonObject resp = responses.poll(remain, TimeUnit.MILLISECONDS);
                    if (resp == null) break;
                    if (resp.has("requestId") && !resp.get("requestId").isJsonNull()
                            && reqId.equals(resp.get("requestId").getAsString())) {
                        return resp;
                    }
                    others.add(resp);
                }
                throw new AssertionError("Timeout waiting RESPONSE for action=" + action);
            } finally {
                responses.addAll(others);
            }
        }

        JsonObject awaitPush(String expectedEvent, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            List<JsonObject> others = new ArrayList<>();
            try {
                while (System.currentTimeMillis() < deadline) {
                    long remain = Math.max(50, deadline - System.currentTimeMillis());
                    JsonObject push = pushes.poll(remain, TimeUnit.MILLISECONDS);
                    if (push == null) return null;
                    if (expectedEvent.equals(push.get("event").getAsString())) {
                        return push;
                    }
                    others.add(push);
                }
                return null;
            } finally {
                pushes.addAll(others);
            }
        }

        void drainPushes() {
            pushes.clear();
        }
    }

    @BeforeAll
    static void init() throws Exception {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);

        UserDao userDao = new UserDao(db);
        GroupRoleDao roleDao = new GroupRoleDao(db);
        GroupDao groupDao = new GroupDao(db);
        GroupInvitationDao invitationDao = new GroupInvitationDao(db);
        EventDao eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);
        AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tokenManager = new TokenManager(
                db.getConfig().getAuthTokenSecret(),
                db.getConfig().getAuthTokenTtlHours());

        SessionRegistry sessionRegistry = new SessionRegistry();
        NotificationService notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(sessionRegistry, notificationService);
        emailSender = new RecordingEmailSender();

        AuthService authService = new AuthService(db, userDao, tokenManager, guard);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher, alarmFiringDao, null, sessionRegistry);
        EventService eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher, alarmFiringDao, sessionRegistry);
        AlarmService alarmService = new AlarmService(
                db, alarmFiringDao, eventDao, groupDao, userDao,
                notificationDao, guard, publisher, sessionRegistry, emailSender);

        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, null, notificationService,
                sessionRegistry, new AuthRateLimiter(), alarmService);

        server = new TeamAlarmHttpServer(
                db.getConfig(), db, authService, dispatcher, sessionRegistry,
                new AuthRateLimiter(), new OriginValidator(List.of(), false));
        server.start("127.0.0.1", 0);
        serverUri = new URI("ws://127.0.0.1:" + server.getPort() + "/ws");

        scheduler = new ReminderScheduler(
                db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                publisher, emailSender, alarmFiringDao, sessionRegistry, 5, 50, 60);
    }

    @AfterAll
    static void teardown() {
        if (scheduler != null) scheduler.stop();
        if (server != null) server.stop();
    }

    @AfterEach
    void cleanup() throws SQLException {
        for (TestWsClient c : openedClients) {
            try {
                if (c.isOpen()) c.closeBlocking();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        openedClients.clear();
        emailSender.clear();

        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM events
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ta_test_%')
                           OR group_id IN (SELECT id FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ta_test_%'))
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM groups
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ta_test_%')
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'ta_test_%'")) {
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    private TestWsClient connectClient() throws InterruptedException {
        TestWsClient c = new TestWsClient(serverUri);
        assertTrue(c.connectBlocking(5, TimeUnit.SECONDS));
        openedClients.add(c);
        return c;
    }

    private JsonObject registerUser(TestWsClient client, String username, String fullName) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("username", username);
        p.addProperty("email", username + "@ta.local");
        p.addProperty("password", "Pass123");
        p.addProperty("fullName", fullName);
        JsonObject resp = client.request("AUTH_REGISTER", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "AUTH_REGISTER failed: " + resp);
        return resp.getAsJsonObject("data");
    }

    private void resumeWithToken(TestWsClient client, String token) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("token", token);
        JsonObject resp = client.request("AUTH_RESUME", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "AUTH_RESUME failed: " + resp);
    }

    private long createGroup(TestWsClient owner, String name) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("name", name);
        JsonObject resp = owner.request("GROUP_CREATE", p);
        assertTrue(resp.get("ok").getAsBoolean());
        return resp.getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();
    }

    private void inviteAndAccept(TestWsClient owner, TestWsClient member, long groupId, String username, String role)
            throws InterruptedException {
        JsonObject inv = new JsonObject();
        inv.addProperty("groupId", groupId);
        inv.addProperty("targetUsernameOrEmail", username);
        inv.addProperty("intendedRole", role);
        JsonObject resp = owner.request("GROUP_INVITE", inv);
        assertTrue(resp.get("ok").getAsBoolean());
        long invId = resp.getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();

        JsonObject acc = new JsonObject();
        acc.addProperty("invitationId", invId);
        assertTrue(member.request("GROUP_INVITE_ACCEPT", acc).get("ok").getAsBoolean());
    }

    private JsonObject createGroupEvent(
            TestWsClient creator, long groupId, String title, OffsetDateTime start, OffsetDateTime end,
            int[] remindMinutes, String recurrenceRule) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("groupId", groupId);
        p.addProperty("title", title);
        p.addProperty("startTime", start.toString());
        p.addProperty("endTime", end.toString());
        JsonArray rems = new JsonArray();
        for (int min : remindMinutes) {
            JsonObject r = new JsonObject();
            r.addProperty("remindBeforeMinutes", min);
            r.addProperty("channel", "WEBSOCKET");
            rems.add(r);
        }
        p.add("reminders", rems);
        if (recurrenceRule != null) {
            p.addProperty("recurrenceRule", recurrenceRule);
            p.addProperty("recurrenceTimezone", "Asia/Ho_Chi_Minh");
        }
        JsonObject resp = creator.request("EVENT_CREATE", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "EVENT_CREATE failed: " + resp);
        return resp.getAsJsonObject("data").getAsJsonObject("event");
    }

    private void backdateReminders(long eventId, int remindBeforeMinutes) throws SQLException {
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE event_reminders
                     SET remind_at = NOW() - INTERVAL '2 seconds', status = 'PENDING', sent_at = NULL
                     WHERE event_id = ? AND remind_before_minutes = ?
                     """)) {
            ps.setLong(1, eventId);
            ps.setInt(2, remindBeforeMinutes);
            assertEquals(1, ps.executeUpdate());
        }
    }

    private static JsonObject findRosterItem(JsonArray roster, long userId) {
        for (JsonElement el : roster) {
            JsonObject obj = el.getAsJsonObject();
            if (obj.get("userId").getAsLong() == userId) return obj;
        }
        return null;
    }

    @Test
    void ackOnOneTabDismissesSecondTabAndBroadcastsReadinessToGroup() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice1 = connectClient();
        JsonObject aliceAuth = registerUser(alice1, "ta_test_a1_" + suf, "Alice One");
        long aliceId = aliceAuth.getAsJsonObject("user").get("id").getAsLong();
        String aliceToken = aliceAuth.get("token").getAsString();

        TestWsClient alice2 = connectClient();
        resumeWithToken(alice2, aliceToken);

        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_b1_" + suf, "Bob One").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice1, "Alarm Group " + suf);
        inviteAndAccept(alice1, bob, gid, "ta_test_b1_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice1, gid, "Morning Standup", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        alice1.drainPushes();
        alice2.drainPushes();
        bob.drainPushes();

        backdateReminders(eventId, 15);
        assertEquals(1, scheduler.runReminderScanCycle());

        JsonObject pA1 = alice1.awaitPush("REMINDER_TRIGGERED", 3000);
        JsonObject pA2 = alice2.awaitPush("REMINDER_TRIGGERED", 3000);
        JsonObject pB = bob.awaitPush("REMINDER_TRIGGERED", 3000);
        assertNotNull(pA1);
        assertNotNull(pA2);
        assertNotNull(pB);

        JsonObject dA1 = pA1.getAsJsonObject("data");
        long firingId = dA1.get("firingId").getAsLong();
        assertTrue(firingId > 0);
        assertEquals("SCHEDULED", dA1.get("triggerReason").getAsString());
        assertEquals(2, dA1.getAsJsonArray("teamRoster").size());
        assertEquals("PENDING", findRosterItem(dA1.getAsJsonArray("teamRoster"), aliceId).get("state").getAsString());

        // Alice acks on tab 1 -> both tabs get ALARM_DISMISSED, Bob gets ALARM_STATE_CHANGED
        JsonObject ackPayload = new JsonObject();
        ackPayload.addProperty("firingId", firingId);
        assertTrue(alice1.request("ALARM_ACK", ackPayload).get("ok").getAsBoolean());

        JsonObject dis1 = alice1.awaitPush("ALARM_DISMISSED", 3000);
        JsonObject dis2 = alice2.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(dis1);
        assertNotNull(dis2);
        assertEquals(firingId, dis1.getAsJsonObject("data").get("firingId").getAsLong());
        assertEquals("ACKED", dis1.getAsJsonObject("data").get("reason").getAsString());
        assertEquals("ACKED", dis2.getAsJsonObject("data").get("reason").getAsString());

        JsonObject stateChanged = bob.awaitPush("ALARM_STATE_CHANGED", 3000);
        assertNotNull(stateChanged);
        JsonArray roster = stateChanged.getAsJsonObject("data").getAsJsonArray("teamRoster");
        assertEquals("ACKED", findRosterItem(roster, aliceId).get("state").getAsString());
        assertEquals("PENDING", findRosterItem(roster, bobId).get("state").getAsString());

        // Query ALARM_EVENT_STATUS
        JsonObject statusReq = new JsonObject();
        statusReq.addProperty("eventId", eventId);
        JsonObject statusResp = bob.request("ALARM_EVENT_STATUS", statusReq);
        assertTrue(statusResp.get("ok").getAsBoolean());
        JsonArray polledRoster = statusResp.getAsJsonObject("data").getAsJsonArray("teamRoster");
        assertEquals(2, polledRoster.size());
        assertTrue(findRosterItem(polledRoster, aliceId).get("online").getAsBoolean());
        assertTrue(findRosterItem(polledRoster, bobId).get("online").getAsBoolean());
    }

    @Test
    void serverSnoozeReTriggersOnlySnoozedUserAndRejectsEndedOccurrence() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_a2_" + suf, "Alice Two");
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_b2_" + suf, "Bob Two").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Snooze Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_b2_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Sync Meeting", start, start.plusMinutes(60), new int[]{15}, null)
                .get("id").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = bob.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        // Bob snoozes 5 minutes
        JsonObject snz = new JsonObject();
        snz.addProperty("firingId", firingId);
        snz.addProperty("snoozeMinutes", 5);
        assertTrue(bob.request("ALARM_SNOOZE", snz).get("ok").getAsBoolean());

        JsonObject bobDismiss = bob.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(bobDismiss);
        assertEquals("SNOOZED", bobDismiss.getAsJsonObject("data").get("reason").getAsString());

        JsonObject aliceState = alice.awaitPush("ALARM_STATE_CHANGED", 3000);
        assertNotNull(aliceState);
        assertEquals("SNOOZED", findRosterItem(aliceState.getAsJsonObject("data").getAsJsonArray("teamRoster"), bobId)
                .get("state").getAsString());

        // Backdate snooze_until and run snooze scan
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE alarm_recipient_states SET snooze_until = NOW() - INTERVAL '1 second' WHERE firing_id = ? AND user_id = ?")) {
            ps.setLong(1, firingId);
            ps.setLong(2, bobId);
            ps.executeUpdate();
        }
        assertEquals(1, scheduler.runSnoozeScanCycle());

        JsonObject bobRering = bob.awaitPush("REMINDER_TRIGGERED", 3000);
        assertNotNull(bobRering);
        assertEquals("SNOOZE", bobRering.getAsJsonObject("data").get("triggerReason").getAsString());
        assertNull(alice.awaitPush("REMINDER_TRIGGERED", 400), "Alice must NOT be re-rung for Bob's snooze");

        // Now mark occurrence as ended in the past: ALARM_SNOOZE must reject with VALIDATION_ERROR
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE alarm_firings SET occurrence_start = NOW() - INTERVAL '2 hours', occurrence_end = NOW() - INTERVAL '1 minute' WHERE id = ?")) {
            ps.setLong(1, firingId);
            ps.executeUpdate();
        }
        JsonObject endedSnz = bob.request("ALARM_SNOOZE", snz);
        assertFalse(endedSnz.get("ok").getAsBoolean());
        assertEquals("VALIDATION_ERROR", endedSnz.getAsJsonObject("error").get("code").getAsString());

        // Due snooze on ended occurrence must become SUPERSEDED without ringing
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE alarm_recipient_states SET state = 'SNOOZED', snooze_until = NOW() - INTERVAL '1 second' WHERE firing_id = ? AND user_id = ?")) {
            ps.setLong(1, firingId);
            ps.setLong(2, bobId);
            ps.executeUpdate();
        }
        bob.drainPushes();
        scheduler.runSnoozeScanCycle();
        assertNull(bob.awaitPush("REMINDER_TRIGGERED", 400), "Expired occurrence snooze must NOT ring");
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT state FROM alarm_recipient_states WHERE firing_id = ? AND user_id = ?")) {
            ps.setLong(1, firingId);
            ps.setLong(2, bobId);
            var rs = ps.executeQuery();
            assertTrue(rs.next());
            assertEquals("SUPERSEDED", rs.getString(1));
        }
    }

    @Test
    void offlineUserReceivesActiveAlarmsCatchUpOnAuthResume() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_a3_" + suf, "Alice Three");
        TestWsClient carol = connectClient();
        JsonObject carolAuth = registerUser(carol, "ta_test_c3_" + suf, "Carol Three");
        String carolToken = carolAuth.get("token").getAsString();

        long gid = createGroup(alice, "Catchup Group " + suf);
        inviteAndAccept(alice, carol, gid, "ta_test_c3_" + suf, "VIEWER");

        // Disconnect Carol BEFORE alarm fires
        carol.closeBlocking();
        OffsetDateTime start = OffsetDateTime.now().plusMinutes(20);
        long eventId = createGroupEvent(alice, gid, "Catchup Review", start, start.plusMinutes(60), new int[]{15}, null)
                .get("id").getAsLong();

        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();

        // Carol reconnects and calls AUTH_RESUME -> receives activeAlarms with CATCH_UP
        TestWsClient carolBack = connectClient();
        JsonObject resumePayload = new JsonObject();
        resumePayload.addProperty("token", carolToken);
        JsonObject resumeResp = carolBack.request("AUTH_RESUME", resumePayload);
        assertTrue(resumeResp.get("ok").getAsBoolean());
        JsonArray activeAlarms = resumeResp.getAsJsonObject("data").getAsJsonArray("activeAlarms");
        assertNotNull(activeAlarms);
        assertEquals(1, activeAlarms.size());
        assertEquals(firingId, activeAlarms.get(0).getAsJsonObject().get("firingId").getAsLong());
        assertEquals("CATCH_UP", activeAlarms.get(0).getAsJsonObject().get("triggerReason").getAsString());

        // After Carol ACKs, reconnecting again returns empty activeAlarms
        JsonObject ackPayload = new JsonObject();
        ackPayload.addProperty("firingId", firingId);
        assertTrue(carolBack.request("ALARM_ACK", ackPayload).get("ok").getAsBoolean());

        TestWsClient carolAgain = connectClient();
        JsonObject resumeResp2 = carolAgain.request("AUTH_RESUME", resumePayload);
        assertEquals(0, resumeResp2.getAsJsonObject("data").getAsJsonArray("activeAlarms").size());
    }

    @Test
    void recurringDailyEventIsolatesFiringsPerOccurrenceAndSupersedesSameOccurrenceMilestones() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        long aliceId = registerUser(alice, "ta_test_a4_" + suf, "Alice Four").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Recurring Group " + suf);
        OffsetDateTime start = OffsetDateTime.now().plusHours(1);
        long eventId = createGroupEvent(
                alice, gid, "Daily Standup", start, start.plusMinutes(30),
                new int[]{30, 5}, "FREQ=DAILY;COUNT=3").get("id").getAsLong();
        alice.drainPushes();

        // Milestone 1 (30m before occ1) fires
        backdateReminders(eventId, 30);
        scheduler.runReminderScanCycle();
        JsonObject occ1First = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data");
        long firing1 = occ1First.get("firingId").getAsLong();
        String occ1StartStr = occ1First.get("occurrenceStart").getAsString();

        // Milestone 2 (5m before SAME occ1) fires -> must supersede firing1 and dismiss it
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE event_reminders SET remind_at = ?::timestamptz - INTERVAL '5 minutes' WHERE event_id = ? AND remind_before_minutes = 5")) {
            ps.setString(1, occ1StartStr);
            ps.setLong(2, eventId);
            ps.executeUpdate();
        }
        // Ensure remind_at is in the past relative to NOW() while preserving occ1Start!
        // Instead update alarm_firings & event_reminders consistently via a tiny offset:
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE event_reminders
                     SET remind_at = NOW() - INTERVAL '1 second', status = 'PENDING', sent_at = NULL
                     WHERE event_id = ? AND remind_before_minutes = 5
                     """)) {
            ps.setLong(1, eventId);
            ps.executeUpdate();
        }
        // Also align firing1 occurrence_start to match remind_at + 5m so it's the exact same occurrence for test
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE alarm_firings SET occurrence_start = (SELECT remind_at + INTERVAL '5 minutes' FROM event_reminders WHERE event_id = ? AND remind_before_minutes = 5) WHERE id = ?")) {
            ps.setLong(1, eventId);
            ps.setLong(2, firing1);
            ps.executeUpdate();
        }
        alice.drainPushes();
        scheduler.runReminderScanCycle();

        JsonObject supersededPush = alice.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(supersededPush);
        assertEquals(firing1, supersededPush.getAsJsonObject("data").get("firingId").getAsLong());
        assertEquals("SUPERSEDED", supersededPush.getAsJsonObject("data").get("reason").getAsString());

        JsonObject occ1Second = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data");
        long firing2 = occ1Second.get("firingId").getAsLong();
        String occ1UpdatedStart = occ1Second.get("occurrenceStart").getAsString();
        assertNotEquals(firing1, firing2);

        // Alice ACKs occ1 (firing2)
        JsonObject ackPayload = new JsonObject();
        ackPayload.addProperty("firingId", firing2);
        assertTrue(alice.request("ALARM_ACK", ackPayload).get("ok").getAsBoolean());

        // Now occ2 (tomorrow) fires via the SAME event_reminders row (remind_before_minutes=30)
        backdateReminders(eventId, 30);
        alice.drainPushes();
        scheduler.runReminderScanCycle();
        JsonObject occ2Data = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data");
        long firing3 = occ2Data.get("firingId").getAsLong();
        assertNotEquals(firing2, firing3);
        assertEquals("PENDING", findRosterItem(occ2Data.getAsJsonArray("teamRoster"), aliceId).get("state").getAsString());

        // Querying occ1 status still preserves Alice = ACKED
        JsonObject statusReq = new JsonObject();
        statusReq.addProperty("eventId", eventId);
        statusReq.addProperty("occurrenceStart", occ1UpdatedStart);
        JsonObject occ1Status = alice.request("ALARM_EVENT_STATUS", statusReq).getAsJsonObject("data");
        assertEquals(firing2, occ1Status.getAsJsonObject("firing").get("id").getAsLong());
        assertEquals("ACKED", findRosterItem(occ1Status.getAsJsonArray("teamRoster"), aliceId).get("state").getAsString());
    }

    @Test
    void decliningRsvpOrCancellingEventDismissesActiveAlarmImmediately() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_a5_" + suf, "Alice Five");
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_b5_" + suf, "Bob Five").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Dismiss Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_b5_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        JsonObject ev = createGroupEvent(alice, gid, "Cancelable Meeting", start, start.plusMinutes(45), new int[]{15}, null);
        long eventId = ev.get("id").getAsLong();
        long version = ev.get("version").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = bob.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        // Bob snoozes, then changes RSVP to DECLINED -> ALARM_DISMISSED & SUPERSEDED
        JsonObject snz = new JsonObject();
        snz.addProperty("firingId", firingId);
        snz.addProperty("snoozeMinutes", 5);
        assertTrue(bob.request("ALARM_SNOOZE", snz).get("ok").getAsBoolean());
        bob.drainPushes();
        alice.drainPushes();

        JsonObject rsvp = new JsonObject();
        rsvp.addProperty("eventId", eventId);
        rsvp.addProperty("rsvpStatus", "DECLINED");
        assertTrue(bob.request("EVENT_RSVP", rsvp).get("ok").getAsBoolean());

        JsonObject bobDis = bob.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(bobDis);
        JsonObject aliceState = alice.awaitPush("ALARM_STATE_CHANGED", 3000);
        assertNotNull(aliceState);
        assertEquals("SUPERSEDED", findRosterItem(aliceState.getAsJsonObject("data").getAsJsonArray("teamRoster"), bobId)
                .get("state").getAsString());

        // Cancelling the event dismisses Alice's active alarm too
        alice.drainPushes();
        JsonObject cancel = new JsonObject();
        cancel.addProperty("eventId", eventId);
        cancel.addProperty("expectedVersion", version);
        assertTrue(alice.request("EVENT_CANCEL", cancel).get("ok").getAsBoolean());

        JsonObject aliceDis = alice.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(aliceDis);
        assertEquals(firingId, aliceDis.getAsJsonObject("data").get("firingId").getAsLong());
        assertEquals("CANCELLED", aliceDis.getAsJsonObject("data").get("reason").getAsString());
    }

    @Test
    void pingWakesOnlineOrSnoozedMemberEnforcesRbacAnd60sCooldown() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        long aliceId = registerUser(alice, "ta_test_pa_" + suf, "Alice Ping").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_pb_" + suf, "Bob Ping").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient carol = connectClient();
        long carolId = registerUser(carol, "ta_test_pc_" + suf, "Carol Editor").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient dave = connectClient();
        registerUser(dave, "ta_test_pd_" + suf, "Dave Viewer");

        long gid = createGroup(alice, "Ping Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_pb_" + suf, "EDITOR");
        inviteAndAccept(alice, carol, gid, "ta_test_pc_" + suf, "EDITOR");
        inviteAndAccept(alice, dave, gid, "ta_test_pd_" + suf, "VIEWER");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Wakeup Standup", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        alice.drainPushes();
        bob.drainPushes();
        carol.drainPushes();
        dave.drainPushes();

        // Bob snoozes 10 min; Carol acks
        JsonObject snz = new JsonObject();
        snz.addProperty("firingId", firingId);
        snz.addProperty("snoozeMinutes", 10);
        assertTrue(bob.request("ALARM_SNOOZE", snz).get("ok").getAsBoolean());
        JsonObject ackC = new JsonObject();
        ackC.addProperty("firingId", firingId);
        assertTrue(carol.request("ALARM_ACK", ackC).get("ok").getAsBoolean());
        alice.drainPushes();
        bob.drainPushes();

        // VIEWER (Dave) & non-creator EDITOR (Carol) cannot ping
        JsonObject pingBob = new JsonObject();
        pingBob.addProperty("firingId", firingId);
        pingBob.addProperty("targetUserId", bobId);
        JsonObject daveResp = dave.request("ALARM_PING", pingBob);
        assertFalse(daveResp.get("ok").getAsBoolean());
        assertEquals("FORBIDDEN", daveResp.getAsJsonObject("error").get("code").getAsString());
        JsonObject carolResp = carol.request("ALARM_PING", pingBob);
        assertFalse(carolResp.get("ok").getAsBoolean());
        assertEquals("FORBIDDEN", carolResp.getAsJsonObject("error").get("code").getAsString());

        // Event creator/OWNER (Alice) pings snoozed Bob -> wakes Bob, NO email (online)
        assertTrue(alice.request("ALARM_PING", pingBob).get("ok").getAsBoolean());
        JsonObject bobNotif = bob.awaitPush("NOTIFICATION_NEW", 3000);
        assertNotNull(bobNotif);
        assertEquals("ALARM_PING", bobNotif.getAsJsonObject("data").getAsJsonObject("notification").get("type").getAsString());
        JsonObject bobRing = bob.awaitPush("REMINDER_TRIGGERED", 3000);
        assertNotNull(bobRing);
        assertEquals("PING", bobRing.getAsJsonObject("data").get("triggerReason").getAsString());
        assertEquals("Alice Ping", bobRing.getAsJsonObject("data").get("pingedByFullName").getAsString());
        assertEquals(0, emailSender.pings.size(), "Online user should not receive ping email fallback");

        // Second immediate ping hits 60s cooldown
        JsonObject cooldownResp = alice.request("ALARM_PING", pingBob);
        assertFalse(cooldownResp.get("ok").getAsBoolean());
        assertEquals("RATE_LIMITED", cooldownResp.getAsJsonObject("error").get("code").getAsString());
        assertTrue(cooldownResp.getAsJsonObject("error").getAsJsonObject("details").get("retryAfterSeconds").getAsInt() > 0);

        // Pinging already-ACKED Carol returns DUPLICATE_CONFLICT
        JsonObject pingCarol = new JsonObject();
        pingCarol.addProperty("firingId", firingId);
        pingCarol.addProperty("targetUserId", carolId);
        JsonObject conflictResp = alice.request("ALARM_PING", pingCarol);
        assertFalse(conflictResp.get("ok").getAsBoolean());
        assertEquals("DUPLICATE_CONFLICT", conflictResp.getAsJsonObject("error").get("code").getAsString());
        assertTrue(aliceId > 0);
    }

    @Test
    void pingSendsEmailFallbackWhenTargetMemberIsOffline() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_ea_" + suf, "Alice Mail");
        TestWsClient carol = connectClient();
        long carolId = registerUser(carol, "ta_test_ec_" + suf, "Carol Offline").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Email Ping Group " + suf);
        inviteAndAccept(alice, carol, gid, "ta_test_ec_" + suf, "VIEWER");
        carol.closeBlocking();
        Thread.sleep(150); // allow server onClose unbind

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Urgent Sync", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();

        JsonObject pingCarol = new JsonObject();
        pingCarol.addProperty("firingId", firingId);
        pingCarol.addProperty("targetUserId", carolId);
        assertTrue(alice.request("ALARM_PING", pingCarol).get("ok").getAsBoolean());

        assertEquals(1, emailSender.pings.size());
        assertEquals(carolId, emailSender.pings.get(0).recipient().getId());
    }

    @Test
    void removingOrLeavingGroupSupersedesPendingGroupAlarms() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_ra_" + suf, "Alice Rm");
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_rb_" + suf, "Bob Rm").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Remove Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_rb_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Group Alarm", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();
        long firingId = bob.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        bob.drainPushes();

        JsonObject rm = new JsonObject();
        rm.addProperty("groupId", gid);
        rm.addProperty("targetUserId", bobId);
        assertTrue(alice.request("GROUP_MEMBER_REMOVE", rm).get("ok").getAsBoolean());

        JsonObject bobDismiss = bob.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(bobDismiss);
        assertEquals(firingId, bobDismiss.getAsJsonObject("data").get("firingId").getAsLong());

        JsonObject statusReq = new JsonObject();
        statusReq.addProperty("eventId", eventId);
        JsonArray roster = alice.request("ALARM_EVENT_STATUS", statusReq).getAsJsonObject("data").getAsJsonArray("teamRoster");
        assertEquals("SUPERSEDED", findRosterItem(roster, bobId).get("state").getAsString());
    }

    @Test
    void batchReminderScanDoesNotPushSupersededEarlierMilestoneForSameOccurrence() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        long aliceId = registerUser(alice, "ta_test_bm_" + suf, "Alice Batch").getAsJsonObject("user").get("id").getAsLong();
        long gid = createGroup(alice, "Batch Group " + suf);

        OffsetDateTime start = OffsetDateTime.now().plusHours(1);
        long eventId = createGroupEvent(alice, gid, "Dual Milestone", start, start.plusMinutes(45), new int[]{30, 5}, null)
                .get("id").getAsLong();
        alice.drainPushes();

        // Backdate BOTH milestones of the SAME occurrence so they are claimed in one batch
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE event_reminders
                     SET remind_at = NOW() - INTERVAL '2 seconds', status = 'PENDING', sent_at = NULL
                     WHERE event_id = ?
                     """)) {
            ps.setLong(1, eventId);
            assertEquals(2, ps.executeUpdate());
        }
        assertEquals(2, scheduler.runReminderScanCycle());

        JsonObject firstRing = alice.awaitPush("REMINDER_TRIGGERED", 3000);
        assertNotNull(firstRing);
        JsonObject firstData = firstRing.getAsJsonObject("data");
        // Only the LATEST milestone (5m) should ring; the superseded 30m milestone must NOT be pushed
        assertEquals(5, firstData.get("remindBeforeMinutes").getAsInt());
        assertEquals(aliceId, firstData.get("eventCreatedBy").getAsLong());
        assertNull(alice.awaitPush("REMINDER_TRIGGERED", 400),
                "Superseded earlier milestone claimed in the same batch must NOT emit a phantom REMINDER_TRIGGERED");
    }

    @Test
    void getEventAlarmStatusDoesNotLeakPriorOccurrenceIntoUnfiredRecurringOccurrence() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_iso_" + suf, "Alice Iso");
        long gid = createGroup(alice, "Iso Group " + suf);

        OffsetDateTime occ1Start = OffsetDateTime.now().plusHours(1);
        long eventId = createGroupEvent(
                alice, gid, "Daily Check", occ1Start, occ1Start.plusMinutes(30),
                new int[]{15}, "FREQ=DAILY;COUNT=3").get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        // Query unfired tomorrow occurrence -> must return firing = null (NOT today's firing)
        OffsetDateTime occ2Start = occ1Start.plusDays(1);
        JsonObject req = new JsonObject();
        req.addProperty("eventId", eventId);
        req.addProperty("occurrenceStart", occ2Start.toString());
        JsonObject resp = alice.request("ALARM_EVENT_STATUS", req);
        assertTrue(resp.get("ok").getAsBoolean());
        JsonElement firingEl = resp.getAsJsonObject("data").get("firing");
        assertTrue(firingEl == null || firingEl.isJsonNull(),
                "Unfired future occurrence must NOT leak a previous occurrence's alarm firing");
    }

    @Test
    void rsvpDeclineAlarmStateChangedPreservesOnlineFlagForConnectedMembers() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        long aliceId = registerUser(alice, "ta_test_oa_" + suf, "Alice On").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_ob_" + suf, "Bob On").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Online Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_ob_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Online Check", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();
        alice.awaitPush("REMINDER_TRIGGERED", 3000);
        alice.drainPushes();

        JsonObject rsvp = new JsonObject();
        rsvp.addProperty("eventId", eventId);
        rsvp.addProperty("rsvpStatus", "DECLINED");
        assertTrue(bob.request("EVENT_RSVP", rsvp).get("ok").getAsBoolean());

        JsonObject stateChanged = alice.awaitPush("ALARM_STATE_CHANGED", 3000);
        assertNotNull(stateChanged);
        JsonArray roster = stateChanged.getAsJsonObject("data").getAsJsonArray("teamRoster");
        assertTrue(findRosterItem(roster, aliceId).get("online").getAsBoolean(),
                "Connected Alice must stay marked online in ALARM_STATE_CHANGED after Bob declines RSVP");
        assertTrue(findRosterItem(roster, bobId).get("online").getAsBoolean(),
                "Connected Bob must stay marked online in ALARM_STATE_CHANGED after declining RSVP");
    }

    @Test
    void cancelAllOnRecurringEventDismissesActiveAlarmsOnChildExceptions() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_ca_" + suf, "Alice Child");
        long gid = createGroup(alice, "Child Exc Group " + suf);

        OffsetDateTime start = OffsetDateTime.now().plusHours(1);
        JsonObject master = createGroupEvent(
                alice, gid, "Weekly Series", start, start.plusMinutes(45),
                new int[]{15}, "FREQ=DAILY;COUNT=3");
        long masterId = master.get("id").getAsLong();
        long masterVer = master.get("version").getAsLong();

        // Create a child exception for occ1 with its own reminder
        OffsetDateTime excStart = start.plusMinutes(10);
        JsonObject upd = new JsonObject();
        upd.addProperty("id", masterId);
        upd.addProperty("expectedVersion", masterVer);
        upd.addProperty("title", "Moved Occ1");
        upd.addProperty("startTime", excStart.toString());
        upd.addProperty("endTime", excStart.plusMinutes(45).toString());
        upd.addProperty("editScope", "THIS");
        upd.addProperty("occurrenceStart", start.toString());
        JsonObject excResp = alice.request("EVENT_UPDATE", upd);
        assertTrue(excResp.get("ok").getAsBoolean());
        long excId = excResp.getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

        // Fire alarm on the child exception
        backdateReminders(excId, 15);
        alice.drainPushes();
        scheduler.runReminderScanCycle();
        long excFiringId = alice.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        alice.drainPushes();

        // Cancel ALL on master -> must also dismiss active firing on child exception
        JsonObject cancel = new JsonObject();
        cancel.addProperty("eventId", masterId);
        cancel.addProperty("expectedVersion", masterVer);
        cancel.addProperty("editScope", "ALL");
        assertTrue(alice.request("EVENT_CANCEL", cancel).get("ok").getAsBoolean());

        JsonObject dismiss = alice.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(dismiss, "Cancelling ALL on recurring master must dismiss active firing on child exception");
        assertEquals(excFiringId, dismiss.getAsJsonObject("data").get("firingId").getAsLong());
        assertEquals("CANCELLED", dismiss.getAsJsonObject("data").get("reason").getAsString());
    }

    @Test
    void deletingGroupDismissesActiveGroupAlarms() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_da_" + suf, "Alice Del");
        TestWsClient bob = connectClient();
        registerUser(bob, "ta_test_db_" + suf, "Bob Del");

        long gid = createGroup(alice, "Delete Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_db_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Doomed Meeting", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();

        long firingId = bob.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        JsonObject del = new JsonObject();
        del.addProperty("groupId", gid);
        assertTrue(alice.request("GROUP_DELETE", del).get("ok").getAsBoolean());

        JsonObject bobDismiss = bob.awaitPush("ALARM_DISMISSED", 3000);
        assertNotNull(bobDismiss, "Deleting group must dismiss active alarms on member clients");
        assertEquals(firingId, bobDismiss.getAsJsonObject("data").get("firingId").getAsLong());
        assertEquals("CANCELLED", bobDismiss.getAsJsonObject("data").get("reason").getAsString());
    }

    @Test
    void expiredSnoozeScanBroadcastsAlarmStateChangedToGroup() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "ta_test_xa_" + suf, "Alice Exp");
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "ta_test_xb_" + suf, "Bob Exp").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Expired Snooze Group " + suf);
        inviteAndAccept(alice, bob, gid, "ta_test_xb_" + suf, "EDITOR");

        OffsetDateTime start = OffsetDateTime.now().plusMinutes(30);
        long eventId = createGroupEvent(alice, gid, "Short Meeting", start, start.plusMinutes(45), new int[]{15}, null)
                .get("id").getAsLong();
        backdateReminders(eventId, 15);
        scheduler.runReminderScanCycle();
        long firingId = bob.awaitPush("REMINDER_TRIGGERED", 3000).getAsJsonObject("data").get("firingId").getAsLong();

        JsonObject snz = new JsonObject();
        snz.addProperty("firingId", firingId);
        snz.addProperty("snoozeMinutes", 5);
        assertTrue(bob.request("ALARM_SNOOZE", snz).get("ok").getAsBoolean());
        assertNotNull(alice.awaitPush("ALARM_STATE_CHANGED", 3000), "Snooze must notify group before draining");
        alice.drainPushes();

        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE alarm_firings
                     SET occurrence_start = NOW() - INTERVAL '2 hours',
                         occurrence_end = NOW() - INTERVAL '1 minute'
                     WHERE id = ?
                     """)) {
            ps.setLong(1, firingId);
            ps.executeUpdate();
        }
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE alarm_recipient_states
                     SET snooze_until = NOW() - INTERVAL '1 second'
                     WHERE firing_id = ? AND user_id = ?
                     """)) {
            ps.setLong(1, firingId);
            ps.setLong(2, bobId);
            ps.executeUpdate();
        }

        scheduler.runSnoozeScanCycle();

        JsonObject stateChanged = alice.awaitPush("ALARM_STATE_CHANGED", 3000);
        assertNotNull(stateChanged, "Expired snooze cleanup must notify group via ALARM_STATE_CHANGED");
        assertEquals("SUPERSEDED", findRosterItem(stateChanged.getAsJsonObject("data").getAsJsonArray("teamRoster"), bobId)
                .get("state").getAsString());
    }
}
