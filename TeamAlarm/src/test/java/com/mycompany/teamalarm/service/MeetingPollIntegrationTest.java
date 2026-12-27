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
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.ReminderStatus;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end WebSocket + PostgreSQL + ReminderScheduler integration tests for Meeting Polls:
 * RBAC, validation, 3-level voting, deadline auto-close, atomic finalize with RSVP mapping,
 * past-slot/reminder handling, double-finalize protection, and member removal vote cleanup.
 */
class MeetingPollIntegrationTest {

    private static DatabaseManager db;
    private static TeamAlarmHttpServer server;
    private static URI serverUri;
    private static ReminderScheduler scheduler;
    private static EventReminderDao reminderDao;

    private final List<TestWsClient> openedClients = new ArrayList<>();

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
            String reqId = "mp-" + seq.getAndIncrement();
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
        reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);
        AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);
        MeetingPollDao meetingPollDao = new MeetingPollDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tokenManager = new TokenManager(
                db.getConfig().getAuthTokenSecret(),
                db.getConfig().getAuthTokenTtlHours());

        SessionRegistry sessionRegistry = new SessionRegistry();
        NotificationService notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(sessionRegistry, notificationService);

        AuthService authService = new AuthService(db, userDao, tokenManager, guard);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher, alarmFiringDao, meetingPollDao);
        EventService eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher, alarmFiringDao);
        AlarmService alarmService = new AlarmService(
                db, alarmFiringDao, eventDao, groupDao, userDao,
                notificationDao, guard, publisher, sessionRegistry, null);
        MeetingPollService pollService = new MeetingPollService(
                db, meetingPollDao, eventDao, participantDao, reminderDao,
                groupDao, notificationDao, guard, publisher);

        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, null, notificationService,
                sessionRegistry, new AuthRateLimiter(), alarmService, pollService);

        server = new TeamAlarmHttpServer(
                db.getConfig(), db, authService, dispatcher, sessionRegistry,
                new AuthRateLimiter(), new OriginValidator(List.of(), false));
        server.start("127.0.0.1", 0);
        serverUri = new URI("ws://127.0.0.1:" + server.getPort() + "/ws");

        scheduler = new ReminderScheduler(
                db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                publisher, null, alarmFiringDao, meetingPollDao, sessionRegistry, 5, 50, 60);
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

        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM events
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'mp_test_%')
                           OR group_id IN (SELECT id FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'mp_test_%'))
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM groups
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'mp_test_%')
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'mp_test_%'")) {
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
        p.addProperty("email", username + "@mp.local");
        p.addProperty("password", "Pass123");
        p.addProperty("fullName", fullName);
        JsonObject resp = client.request("AUTH_REGISTER", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "AUTH_REGISTER failed: " + resp);
        return resp.getAsJsonObject("data");
    }

    private long createGroup(TestWsClient owner, String name) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("name", name);
        return owner.request("GROUP_CREATE", p).getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();
    }

    private void inviteAndAccept(TestWsClient owner, TestWsClient member, long groupId, String username, String role)
            throws InterruptedException {
        JsonObject inv = new JsonObject();
        inv.addProperty("groupId", groupId);
        inv.addProperty("targetUsernameOrEmail", username);
        inv.addProperty("intendedRole", role);
        long invId = owner.request("GROUP_INVITE", inv).getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();
        JsonObject acc = new JsonObject();
        acc.addProperty("invitationId", invId);
        assertTrue(member.request("GROUP_INVITE_ACCEPT", acc).get("ok").getAsBoolean());
    }

    private static JsonObject slot(OffsetDateTime start, OffsetDateTime end) {
        JsonObject o = new JsonObject();
        o.addProperty("startTime", start.toString());
        o.addProperty("endTime", end.toString());
        return o;
    }

    private static JsonObject voteEntry(long optionId, String voteValue) {
        JsonObject o = new JsonObject();
        o.addProperty("optionId", optionId);
        if (voteValue == null) o.add("voteValue", com.google.gson.JsonNull.INSTANCE);
        else o.addProperty("voteValue", voteValue);
        return o;
    }

    @Test
    void rbacAndValidationRulesOnCreateAndVote() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "mp_test_a1_" + suf, "Alice");
        TestWsClient carol = connectClient();
        registerUser(carol, "mp_test_c1_" + suf, "Carol Editor");
        TestWsClient dave = connectClient();
        registerUser(dave, "mp_test_d1_" + suf, "Dave Viewer");

        long gid = createGroup(alice, "Poll Group " + suf);
        inviteAndAccept(alice, carol, gid, "mp_test_c1_" + suf, "EDITOR");
        inviteAndAccept(alice, dave, gid, "mp_test_d1_" + suf, "VIEWER");

        OffsetDateTime t1 = OffsetDateTime.now().plusDays(1);
        OffsetDateTime t2 = OffsetDateTime.now().plusDays(2);

        // VIEWER cannot create poll
        JsonObject viewerCreate = new JsonObject();
        viewerCreate.addProperty("groupId", gid);
        viewerCreate.addProperty("title", "Viewer Poll");
        viewerCreate.addProperty("durationMinutes", 60);
        JsonArray opts = new JsonArray();
        opts.add(slot(t1, t1.plusHours(1)));
        opts.add(slot(t2, t2.plusHours(1)));
        viewerCreate.add("options", opts);
        JsonObject vcResp = dave.request("POLL_CREATE", viewerCreate);
        assertFalse(vcResp.get("ok").getAsBoolean());
        assertEquals("FORBIDDEN", vcResp.getAsJsonObject("error").get("code").getAsString());

        // Reject < 2 options
        JsonObject oneOpt = viewerCreate.deepCopy();
        JsonArray single = new JsonArray();
        single.add(slot(t1, t1.plusHours(1)));
        oneOpt.add("options", single);
        assertEquals("VALIDATION_ERROR", alice.request("POLL_CREATE", oneOpt).getAsJsonObject("error").get("code").getAsString());

        // Reject inverted slot
        JsonObject inverted = viewerCreate.deepCopy();
        JsonArray invOpts = new JsonArray();
        invOpts.add(slot(t1.plusHours(2), t1.plusHours(1)));
        invOpts.add(slot(t2, t2.plusHours(1)));
        inverted.add("options", invOpts);
        assertEquals("VALIDATION_ERROR", alice.request("POLL_CREATE", inverted).getAsJsonObject("error").get("code").getAsString());

        // Reject duplicate slot instants (different timezone offsets representing same instant)
        JsonObject dup = viewerCreate.deepCopy();
        JsonArray dupOpts = new JsonArray();
        dupOpts.add(slot(t1, t1.plusHours(1)));
        dupOpts.add(slot(t1.toInstant().atOffset(java.time.ZoneOffset.UTC), t1.plusHours(1).toInstant().atOffset(java.time.ZoneOffset.UTC)));
        dup.add("options", dupOpts);
        assertEquals("VALIDATION_ERROR", alice.request("POLL_CREATE", dup).getAsJsonObject("error").get("code").getAsString());

        // Reject past deadline
        JsonObject pastDl = viewerCreate.deepCopy();
        pastDl.addProperty("deadlineAt", OffsetDateTime.now().minusMinutes(5).toString());
        assertEquals("VALIDATION_ERROR", alice.request("POLL_CREATE", pastDl).getAsJsonObject("error").get("code").getAsString());

        // EDITOR creates two valid polls
        JsonObject create1 = viewerCreate.deepCopy();
        create1.addProperty("title", "Sprint Planning");
        JsonObject poll1Resp = carol.request("POLL_CREATE", create1);
        assertTrue(poll1Resp.get("ok").getAsBoolean(), () -> "EDITOR create failed: " + poll1Resp);
        JsonObject poll1 = poll1Resp.getAsJsonObject("data").getAsJsonObject("poll");
        long poll1Id = poll1.get("id").getAsLong();
        long opt1A = poll1.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();
        long opt1B = poll1.getAsJsonArray("options").get(1).getAsJsonObject().get("id").getAsLong();

        JsonObject create2 = viewerCreate.deepCopy();
        create2.addProperty("title", "Other Poll");
        JsonObject poll2 = alice.request("POLL_CREATE", create2).getAsJsonObject("data").getAsJsonObject("poll");
        long opt2A = poll2.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();

        // Cross-poll optionId injection rejected atomically without saving opt1A
        JsonObject badVote = new JsonObject();
        badVote.addProperty("pollId", poll1Id);
        JsonArray badVotes = new JsonArray();
        badVotes.add(voteEntry(opt1A, "YES"));
        badVotes.add(voteEntry(opt2A, "NO"));
        badVote.add("votes", badVotes);
        assertEquals("VALIDATION_ERROR", dave.request("POLL_VOTE", badVote).getAsJsonObject("error").get("code").getAsString());
        assertEquals(0, dave.request("POLL_DETAIL", badVote).getAsJsonObject("data").getAsJsonObject("poll").get("voterCount").getAsInt());

        // Check unvotedOpenCount before Dave votes (2 open polls)
        assertEquals(2, dave.request("POLL_LIST", new JsonObject()).getAsJsonObject("data").get("unvotedOpenCount").getAsInt());

        // VIEWER votes YES / IF_NEEDED
        alice.drainPushes();
        JsonObject goodVote = new JsonObject();
        goodVote.addProperty("pollId", poll1Id);
        JsonArray gv = new JsonArray();
        gv.add(voteEntry(opt1A, "YES"));
        gv.add(voteEntry(opt1B, "IF_NEEDED"));
        goodVote.add("votes", gv);
        JsonObject votedResp = dave.request("POLL_VOTE", goodVote);
        assertTrue(votedResp.get("ok").getAsBoolean());
        assertEquals(1, votedResp.getAsJsonObject("data").getAsJsonObject("poll").get("voterCount").getAsInt());
        assertEquals(1, dave.request("POLL_LIST", new JsonObject()).getAsJsonObject("data").get("unvotedOpenCount").getAsInt());

        JsonObject votedPush = alice.awaitPush("POLL_CHANGED", 3000);
        assertNotNull(votedPush);
        assertEquals("VOTED", votedPush.getAsJsonObject("data").get("changeType").getAsString());

        // Clearing votes sets voterCount back to 0
        JsonObject clearVote = new JsonObject();
        clearVote.addProperty("pollId", poll1Id);
        JsonArray cv = new JsonArray();
        cv.add(voteEntry(opt1A, null));
        cv.add(voteEntry(opt1B, null));
        clearVote.add("votes", cv);
        assertEquals(0, dave.request("POLL_VOTE", clearVote).getAsJsonObject("data").getAsJsonObject("poll").get("voterCount").getAsInt());
    }

    @Test
    void schedulerAutoClosesExpiredPollsAndNotifiesCreator() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "mp_test_a2_" + suf, "Alice");
        TestWsClient bob = connectClient();
        registerUser(bob, "mp_test_b2_" + suf, "Bob");

        long gid = createGroup(alice, "Deadline Group " + suf);
        inviteAndAccept(alice, bob, gid, "mp_test_b2_" + suf, "EDITOR");

        OffsetDateTime t1 = OffsetDateTime.now().plusDays(1);
        OffsetDateTime t2 = OffsetDateTime.now().plusDays(2);
        JsonObject create = new JsonObject();
        create.addProperty("groupId", gid);
        create.addProperty("title", "Deadline Poll");
        create.addProperty("durationMinutes", 60);
        create.addProperty("deadlineAt", OffsetDateTime.now().plusHours(1).toString());
        JsonArray opts = new JsonArray();
        opts.add(slot(t1, t1.plusHours(1)));
        opts.add(slot(t2, t2.plusHours(1)));
        create.add("options", opts);
        JsonObject poll = alice.request("POLL_CREATE", create).getAsJsonObject("data").getAsJsonObject("poll");
        long pollId = poll.get("id").getAsLong();
        long opt1 = poll.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();
        alice.drainPushes();
        bob.drainPushes();

        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE meeting_polls SET deadline_at = NOW() - INTERVAL '2 seconds' WHERE id = ?")) {
            ps.setLong(1, pollId);
            ps.executeUpdate();
        }
        assertEquals(1, scheduler.runPollDeadlineCycle());

        JsonObject notif = alice.awaitPush("NOTIFICATION_NEW", 3000);
        assertNotNull(notif);
        assertEquals("POLL_CLOSED", notif.getAsJsonObject("data").getAsJsonObject("notification").get("type").getAsString());
        JsonObject closedPush = bob.awaitPush("POLL_CHANGED", 3000);
        assertNotNull(closedPush);
        assertEquals("CLOSED", closedPush.getAsJsonObject("data").get("changeType").getAsString());

        // Voting on CLOSED poll rejected
        JsonObject vote = new JsonObject();
        vote.addProperty("pollId", pollId);
        JsonArray arr = new JsonArray();
        arr.add(voteEntry(opt1, "YES"));
        vote.add("votes", arr);
        assertEquals("VALIDATION_ERROR", bob.request("POLL_VOTE", vote).getAsJsonObject("error").get("code").getAsString());

        // Reopen clears expired deadline and allows voting again
        JsonObject reopen = new JsonObject();
        reopen.addProperty("pollId", pollId);
        JsonObject reopened = alice.request("POLL_REOPEN", reopen);
        assertTrue(reopened.get("ok").getAsBoolean());
        assertEquals("OPEN", reopened.getAsJsonObject("data").getAsJsonObject("poll").get("status").getAsString());
        assertTrue(bob.request("POLL_VOTE", vote).get("ok").getAsBoolean());
    }

    @Test
    void atomicFinalizeCreatesEventMapsAllFourRsvpStatesAndBlocksPastOrDoubleFinalize() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        long aliceId = registerUser(alice, "mp_test_fa_" + suf, "Alice Owner").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "mp_test_fb_" + suf, "Bob Yes").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient carol = connectClient();
        long carolId = registerUser(carol, "mp_test_fc_" + suf, "Carol Maybe").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient dave = connectClient();
        long daveId = registerUser(dave, "mp_test_fd_" + suf, "Dave No").getAsJsonObject("user").get("id").getAsLong();
        TestWsClient eve = connectClient();
        long eveId = registerUser(eve, "mp_test_fe_" + suf, "Eve Unvoted").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Finalize Group " + suf);
        inviteAndAccept(alice, bob, gid, "mp_test_fb_" + suf, "EDITOR");
        inviteAndAccept(alice, carol, gid, "mp_test_fc_" + suf, "EDITOR");
        inviteAndAccept(alice, dave, gid, "mp_test_fd_" + suf, "VIEWER");
        inviteAndAccept(alice, eve, gid, "mp_test_fe_" + suf, "VIEWER");

        OffsetDateTime soonStart = OffsetDateTime.now().plusMinutes(5);
        OffsetDateTime laterStart = OffsetDateTime.now().plusDays(1);
        JsonObject create = new JsonObject();
        create.addProperty("groupId", gid);
        create.addProperty("title", "Final Review");
        create.addProperty("location", "Room B204");
        create.addProperty("durationMinutes", 60);
        JsonArray opts = new JsonArray();
        opts.add(slot(soonStart, soonStart.plusMinutes(60)));
        opts.add(slot(laterStart, laterStart.plusMinutes(60)));
        create.add("options", opts);

        JsonObject poll = alice.request("POLL_CREATE", create).getAsJsonObject("data").getAsJsonObject("poll");
        long pollId = poll.get("id").getAsLong();
        long optSoon = poll.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();
        long optLater = poll.getAsJsonArray("options").get(1).getAsJsonObject().get("id").getAsLong();

        // Votes on optSoon: Bob=YES, Carol=IF_NEEDED, Dave=NO, Alice/Eve unvoted
        for (Object[] row : new Object[][]{{bob, "YES"}, {carol, "IF_NEEDED"}, {dave, "NO"}}) {
            TestWsClient c = (TestWsClient) row[0];
            String v = (String) row[1];
            JsonObject vp = new JsonObject();
            vp.addProperty("pollId", pollId);
            JsonArray arr = new JsonArray();
            arr.add(voteEntry(optSoon, v));
            vp.add("votes", arr);
            assertTrue(c.request("POLL_VOTE", vp).get("ok").getAsBoolean());
        }

        // Reject finalizing an option whose endTime is already in the past
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE meeting_poll_options SET start_time = NOW() - INTERVAL '2 hours', end_time = NOW() - INTERVAL '1 hour' WHERE id = ?")) {
            ps.setLong(1, optLater);
            ps.executeUpdate();
        }
        JsonObject badFin = new JsonObject();
        badFin.addProperty("pollId", pollId);
        badFin.addProperty("optionId", optLater);
        assertEquals("VALIDATION_ERROR", alice.request("POLL_FINALIZE", badFin).getAsJsonObject("error").get("code").getAsString());

        // Finalize optSoon (starts in 5m with default 15m reminder -> reminder must be CANCELLED)
        bob.drainPushes();
        JsonObject fin = new JsonObject();
        fin.addProperty("pollId", pollId);
        fin.addProperty("optionId", optSoon);
        fin.addProperty("color", "#10B981");
        JsonObject finResp = alice.request("POLL_FINALIZE", fin);
        assertTrue(finResp.get("ok").getAsBoolean(), () -> "POLL_FINALIZE failed: " + finResp);
        JsonObject finData = finResp.getAsJsonObject("data");
        long eventId = finData.getAsJsonObject("event").get("id").getAsLong();
        assertEquals("FINALIZED", finData.getAsJsonObject("poll").get("status").getAsString());
        assertEquals(eventId, finData.getAsJsonObject("poll").get("finalizedEventId").getAsLong());

        // Verify all 4 RSVP states mapped accurately
        Map<Long, String> rsvpByUser = new HashMap<>();
        for (JsonElement el : finData.getAsJsonObject("event").getAsJsonArray("participants")) {
            JsonObject pObj = el.getAsJsonObject();
            rsvpByUser.put(pObj.get("userId").getAsLong(), pObj.get("rsvpStatus").getAsString());
        }
        assertEquals("ACCEPTED", rsvpByUser.get(aliceId));
        assertEquals("ACCEPTED", rsvpByUser.get(bobId));
        assertEquals("TENTATIVE", rsvpByUser.get(carolId));
        assertEquals("DECLINED", rsvpByUser.get(daveId));
        assertEquals("PENDING", rsvpByUser.get(eveId));

        // Verify default 15m reminder (10m in the past) was saved as CANCELLED
        var rems = reminderDao.findByEventId(eventId);
        assertEquals(1, rems.size());
        assertEquals(ReminderStatus.CANCELLED, rems.get(0).getStatus());

        // Bob receives EVENT_CHANGED, POLL_CHANGED, NOTIFICATION_NEW
        assertNotNull(bob.awaitPush("EVENT_CHANGED", 3000));
        assertEquals("FINALIZED", bob.awaitPush("POLL_CHANGED", 3000).getAsJsonObject("data").get("changeType").getAsString());
        assertEquals("POLL_FINALIZED", bob.awaitPush("NOTIFICATION_NEW", 3000)
                .getAsJsonObject("data").getAsJsonObject("notification").get("type").getAsString());

        // Second finalize rejected with DUPLICATE_CONFLICT
        JsonObject dupFin = alice.request("POLL_FINALIZE", fin);
        assertFalse(dupFin.get("ok").getAsBoolean());
        assertEquals("DUPLICATE_CONFLICT", dupFin.getAsJsonObject("error").get("code").getAsString());
    }

    @Test
    void removingMemberCleansUpVotesInUnfinalizedPollsOnly() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "mp_test_ra_" + suf, "Alice");
        TestWsClient bob = connectClient();
        long bobId = registerUser(bob, "mp_test_rb_" + suf, "Bob").getAsJsonObject("user").get("id").getAsLong();

        long gid = createGroup(alice, "Cleanup Group " + suf);
        inviteAndAccept(alice, bob, gid, "mp_test_rb_" + suf, "EDITOR");

        OffsetDateTime t1 = OffsetDateTime.now().plusDays(1);
        OffsetDateTime t2 = OffsetDateTime.now().plusDays(2);
        JsonObject create = new JsonObject();
        create.addProperty("groupId", gid);
        create.addProperty("title", "Open Poll");
        create.addProperty("durationMinutes", 60);
        JsonArray opts = new JsonArray();
        opts.add(slot(t1, t1.plusHours(1)));
        opts.add(slot(t2, t2.plusHours(1)));
        create.add("options", opts);

        JsonObject openPoll = alice.request("POLL_CREATE", create).getAsJsonObject("data").getAsJsonObject("poll");
        long openPollId = openPoll.get("id").getAsLong();
        long openOpt1 = openPoll.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();

        create.addProperty("title", "Finalized Poll");
        JsonObject finPoll = alice.request("POLL_CREATE", create).getAsJsonObject("data").getAsJsonObject("poll");
        long finPollId = finPoll.get("id").getAsLong();
        long finOpt1 = finPoll.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsLong();

        for (long[] pair : new long[][]{{openPollId, openOpt1}, {finPollId, finOpt1}}) {
            JsonObject vp = new JsonObject();
            vp.addProperty("pollId", pair[0]);
            JsonArray arr = new JsonArray();
            arr.add(voteEntry(pair[1], "YES"));
            vp.add("votes", arr);
            assertTrue(bob.request("POLL_VOTE", vp).get("ok").getAsBoolean());
        }

        JsonObject fin = new JsonObject();
        fin.addProperty("pollId", finPollId);
        fin.addProperty("optionId", finOpt1);
        assertTrue(alice.request("POLL_FINALIZE", fin).get("ok").getAsBoolean());

        // Remove Bob -> vote removed from openPoll, preserved on finPoll
        JsonObject rm = new JsonObject();
        rm.addProperty("groupId", gid);
        rm.addProperty("targetUserId", bobId);
        assertTrue(alice.request("GROUP_MEMBER_REMOVE", rm).get("ok").getAsBoolean());

        JsonObject openDetailReq = new JsonObject();
        openDetailReq.addProperty("pollId", openPollId);
        assertEquals(0, alice.request("POLL_DETAIL", openDetailReq).getAsJsonObject("data").getAsJsonObject("poll").get("voterCount").getAsInt());

        JsonObject finDetailReq = new JsonObject();
        finDetailReq.addProperty("pollId", finPollId);
        assertEquals(1, alice.request("POLL_DETAIL", finDetailReq).getAsJsonObject("data").getAsJsonObject("poll").get("voterCount").getAsInt());
    }

    @Test
    void rejectsPollTitleOrLocationLongerThan150Chars() throws Exception {
        String suf = String.valueOf(System.nanoTime());
        TestWsClient alice = connectClient();
        registerUser(alice, "mp_test_len_" + suf, "Alice Len");
        long gid = createGroup(alice, "Len Group " + suf);

        OffsetDateTime t1 = OffsetDateTime.now().plusDays(1);
        OffsetDateTime t2 = OffsetDateTime.now().plusDays(2);
        JsonObject create = new JsonObject();
        create.addProperty("groupId", gid);
        create.addProperty("title", "A".repeat(151));
        create.addProperty("durationMinutes", 60);
        JsonArray opts = new JsonArray();
        opts.add(slot(t1, t1.plusHours(1)));
        opts.add(slot(t2, t2.plusHours(1)));
        create.add("options", opts);

        JsonObject longTitle = alice.request("POLL_CREATE", create);
        assertFalse(longTitle.get("ok").getAsBoolean());
        assertEquals("VALIDATION_ERROR", longTitle.getAsJsonObject("error").get("code").getAsString());

        create.addProperty("title", "Valid Title");
        create.addProperty("location", "L".repeat(151));
        JsonObject longLoc = alice.request("POLL_CREATE", create);
        assertFalse(longLoc.get("ok").getAsBoolean());
        assertEquals("VALIDATION_ERROR", longLoc.getAsJsonObject("error").get("code").getAsString());
    }
}
