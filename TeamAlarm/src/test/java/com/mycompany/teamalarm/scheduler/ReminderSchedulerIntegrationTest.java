package com.mycompany.teamalarm.scheduler;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.ReminderStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.web.TeamAlarmHttpServer;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
import java.net.InetSocketAddress;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử tích hợp End-to-End cho Giai đoạn 5 (ReminderScheduler, EmailSender mock, Auto-Complete)
 * kết hợp WebSocketServer & WebSocketClient thật trên group_scheduler_db.
 */
class ReminderSchedulerIntegrationTest {

    private static DatabaseManager db;
    private static EventDao eventDao;
    private static EventReminderDao reminderDao;
    private static NotificationService notificationService;
    private static TeamAlarmHttpServer server;
    private static URI serverUri;
    private static ReminderScheduler scheduler;
    private static RecordingEmailSender emailSender;

    private final List<TestWsClient> openedClients = new ArrayList<>();

    static final class RecordingEmailSender implements EmailSender {
        record SentEmail(EventReminder reminder, List<User> recipients) {
        }

        final List<SentEmail> sent = new CopyOnWriteArrayList<>();

        void clear() {
            sent.clear();
        }

        @Override
        public void sendReminderAsync(EventReminder reminder, List<User> recipients) {
            sent.add(new SentEmail(reminder, List.copyOf(recipients)));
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
        public void onOpen(ServerHandshake handshakedata) {
        }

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
        public void onClose(int code, String reason, boolean remote) {
        }

        @Override
        public void onError(Exception ex) {
        }

        JsonObject request(String action, JsonObject payload) throws InterruptedException {
            String reqId = "req-" + seq.getAndIncrement();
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
                    if (resp == null) {
                        break;
                    }
                    if (resp.has("requestId") && !resp.get("requestId").isJsonNull()
                            && reqId.equals(resp.get("requestId").getAsString())) {
                        return resp;
                    }
                    others.add(resp);
                }
                throw new AssertionError("Hết thời gian chờ RESPONSE cho action=" + action);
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
                    if (push == null) {
                        return null;
                    }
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
        eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tokenManager = new TokenManager(
                db.getConfig().getAuthTokenSecret(),
                db.getConfig().getAuthTokenTtlHours());

        SessionRegistry sessionRegistry = new SessionRegistry();
        notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(sessionRegistry, notificationService);
        emailSender = new RecordingEmailSender();

        AuthService authService = new AuthService(db, userDao, tokenManager, guard);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher);
        EventService eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher);

        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, notificationService, sessionRegistry);

        server = new TeamAlarmHttpServer(
                db.getConfig(),
                db,
                authService,
                dispatcher,
                sessionRegistry,
                new AuthRateLimiter(),
                new OriginValidator(List.of(), false));
        server.start("127.0.0.1", 0);
        assertTrue(server.getPort() > 0);
        serverUri = new URI("ws://127.0.0.1:" + server.getPort() + "/ws");

        scheduler = new ReminderScheduler(
                db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                publisher, emailSender, 5, 50, 60);
    }

    @AfterAll
    static void teardown() {
        if (scheduler != null) {
            scheduler.stop();
        }
        if (server != null) {
            server.stop();
        }
    }

    @AfterEach
    void cleanup() throws SQLException {
        for (TestWsClient c : openedClients) {
            try {
                if (c.isOpen()) {
                    c.closeBlocking();
                }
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
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'sch_test_%')
                           OR group_id IN (SELECT id FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'sch_test_%'))
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM groups
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'sch_test_%')
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'sch_test_%'")) {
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

    private static JsonObject registerUser(TestWsClient client, String username, String fullName) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("username", username);
        p.addProperty("email", username + "@sch.local");
        p.addProperty("password", "Pass123");
        p.addProperty("fullName", fullName);
        JsonObject resp = client.request("AUTH_REGISTER", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "AUTH_REGISTER lỗi: " + resp);
        return resp.getAsJsonObject("data");
    }

    @Test
    void testBothChannelReminderPushFilterDeclinedAndOfflineCatchUp() throws Exception {
        TestWsClient alice = connectClient();
        TestWsClient bob = connectClient();
        TestWsClient carol = connectClient();

        long aliceId = registerUser(alice, "sch_test_alice", "Alice Scheduler").getAsJsonObject("user").get("id").getAsLong();
        long bobId = registerUser(bob, "sch_test_bob", "Bob Offline").getAsJsonObject("user").get("id").getAsLong();
        long carolId = registerUser(carol, "sch_test_carol", "Carol Declined").getAsJsonObject("user").get("id").getAsLong();

        // Alice tạo nhóm, mời Bob & Carol
        JsonObject grp = new JsonObject();
        grp.addProperty("name", "Nhóm Test Scheduler");
        long groupId = alice.request("GROUP_CREATE", grp)
                .getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();

        JsonObject invBob = new JsonObject();
        invBob.addProperty("groupId", groupId);
        invBob.addProperty("targetUsernameOrEmail", "sch_test_bob");
        invBob.addProperty("intendedRole", "EDITOR");
        long invBobId = alice.request("GROUP_INVITE", invBob)
                .getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();
        JsonObject accBob = new JsonObject();
        accBob.addProperty("invitationId", invBobId);
        assertTrue(bob.request("GROUP_INVITE_ACCEPT", accBob).get("ok").getAsBoolean());

        JsonObject invCarol = new JsonObject();
        invCarol.addProperty("groupId", groupId);
        invCarol.addProperty("targetUsernameOrEmail", "sch_test_carol");
        invCarol.addProperty("intendedRole", "VIEWER");
        long invCarolId = alice.request("GROUP_INVITE", invCarol)
                .getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();
        JsonObject accCarol = new JsonObject();
        accCarol.addProperty("invitationId", invCarolId);
        assertTrue(carol.request("GROUP_INVITE_ACCEPT", accCarol).get("ok").getAsBoolean());

        // Tạo lịch nhóm tương lai (mảng reminders rỗng để ta tự chèn mốc quá hạn qua DAO test scheduler)
        OffsetDateTime start = OffsetDateTime.now().plusHours(1);
        JsonObject evCreate = new JsonObject();
        evCreate.addProperty("groupId", groupId);
        evCreate.addProperty("title", "Họp Kiểm Thử Nhắc Nhở");
        evCreate.addProperty("startTime", start.toString());
        evCreate.addProperty("endTime", start.plusHours(1).toString());
        evCreate.add("reminders", new com.google.gson.JsonArray());
        long eventId = alice.request("EVENT_CREATE", evCreate)
                .getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

        // Carol bấm DECLINED
        JsonObject rsvpCarol = new JsonObject();
        rsvpCarol.addProperty("eventId", eventId);
        rsvpCarol.addProperty("rsvpStatus", "DECLINED");
        assertTrue(carol.request("EVENT_RSVP", rsvpCarol).get("ok").getAsBoolean());

        // Đánh dấu đã đọc/nhận các thông báo cũ rồi cho Bob offline
        notificationService.markDeliveredBatch(
                notificationService.getUndelivered(bobId).stream().map(Notification::getId).toList());
        bob.closeBlocking();
        alice.drainPushes();
        carol.drainPushes();
        emailSender.clear();

        // Chèn trực tiếp 1 mốc nhắc BOTH đã đến hạn (NOW() - 1 phút)
        EventReminder dueReminder = reminderDao.insert(new EventReminder(
                eventId, 15, OffsetDateTime.now().minusMinutes(1), ReminderChannel.BOTH));

        // Chạy quét lần 1
        assertTrue(scheduler.runReminderScanCycle() >= 1);

        // Alice (online, ACCEPTED) nhận cả NOTIFICATION_NEW (REMINDER) và REMINDER_TRIGGERED
        JsonObject aliceNotif = alice.awaitPush("NOTIFICATION_NEW", 3000);
        assertNotNull(aliceNotif);
        assertEquals("REMINDER", aliceNotif.getAsJsonObject("data").getAsJsonObject("notification").get("type").getAsString());

        JsonObject aliceAlarm = alice.awaitPush("REMINDER_TRIGGERED", 3000);
        assertNotNull(aliceAlarm);
        JsonObject alarmData = aliceAlarm.getAsJsonObject("data");
        assertEquals(dueReminder.getId(), alarmData.get("reminderId").getAsLong());
        assertEquals(eventId, alarmData.get("eventId").getAsLong());
        assertEquals("Họp Kiểm Thử Nhắc Nhở", alarmData.get("eventTitle").getAsString());
        assertEquals("Nhóm Test Scheduler", alarmData.get("groupName").getAsString());
        assertTrue(notificationService.getUndelivered(aliceId).isEmpty());

        // Bob (offline, PENDING) có 1 thông báo REMINDER chưa đẩy (is_delivered = FALSE)
        List<Notification> bobUndelivered = notificationService.getUndelivered(bobId);
        assertTrue(bobUndelivered.stream().anyMatch(n ->
                n.getType() == NotificationType.REMINDER && eventId == n.getEventId()));

        // Carol (online, DECLINED) KHÔNG nhận bất kỳ push hoặc notification REMINDER nào
        assertNull(carol.awaitPush("REMINDER_TRIGGERED", 400));
        assertFalse(notificationService.getRecent(carolId, 10, false).stream()
                .anyMatch(n -> n.getType() == NotificationType.REMINDER && eventId == n.getEventId()));

        // EmailSender nhận đúng [Alice, Bob] (bỏ qua Carol)
        var matchingMail = emailSender.sent.stream()
                .filter(s -> s.reminder().getId().equals(dueReminder.getId()))
                .findFirst()
                .orElseThrow();
        Set<Long> mailRecipientIds = matchingMail.recipients().stream().map(User::getId).collect(Collectors.toSet());
        assertEquals(Set.of(aliceId, bobId), mailRecipientIds);

        // Chạy quét lần 2 -> không gửi trùng nhắc nhở của eventId này
        emailSender.clear();
        scheduler.runReminderScanCycle();
        assertFalse(emailSender.sent.stream().anyMatch(s -> s.reminder().getId().equals(dueReminder.getId())));
    }

    @Test
    void testEmailOnlyChannelDoesNotPushWebSocketPopup() throws Exception {
        TestWsClient userClient = connectClient();
        long userId = registerUser(userClient, "sch_test_mailonly", "Mail Only User")
                .getAsJsonObject("user").get("id").getAsLong();

        OffsetDateTime start = OffsetDateTime.now().plusHours(1);
        JsonObject evCreate = new JsonObject();
        evCreate.addProperty("title", "Lịch Chỉ Gửi Email");
        evCreate.addProperty("startTime", start.toString());
        evCreate.addProperty("endTime", start.plusHours(1).toString());
        evCreate.add("reminders", new com.google.gson.JsonArray());
        long eventId = userClient.request("EVENT_CREATE", evCreate)
                .getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

        userClient.drainPushes();
        emailSender.clear();

        EventReminder dueEmail = reminderDao.insert(new EventReminder(
                eventId, 10, OffsetDateTime.now().minusMinutes(1), ReminderChannel.EMAIL));

        scheduler.runReminderScanCycle();

        assertTrue(emailSender.sent.stream().anyMatch(s ->
                s.reminder().getId().equals(dueEmail.getId())
                        && s.recipients().size() == 1
                        && s.recipients().get(0).getId().equals(userId)));
        assertNull(userClient.awaitPush("REMINDER_TRIGGERED", 400));
        assertNull(userClient.awaitPush("NOTIFICATION_NEW", 200));
    }

    @Test
    void testAutoCompleteExpiredEventsAndSuppressStaleAlarm() throws Exception {
        TestWsClient userClient = connectClient();
        long userId = registerUser(userClient, "sch_test_complete", "AutoComplete User")
                .getAsJsonObject("user").get("id").getAsLong();

        // Tạo trực tiếp sự kiện đã kết thúc (end_time = NOW() - 10 phút) kèm 1 mốc nhắc PENDING quá hạn
        OffsetDateTime now = OffsetDateTime.now();
        Event expired = new Event();
        expired.setCreatedBy(userId);
        expired.setTitle("Sự Kiện Đã Qua");
        expired.setStartTime(now.minusHours(2));
        expired.setEndTime(now.minusMinutes(10));
        expired.setStatus(EventStatus.SCHEDULED);
        Event savedEvent = eventDao.insert(expired);

        reminderDao.insert(new EventReminder(
                savedEvent.getId(), 15, now.minusHours(2).minusMinutes(15), ReminderChannel.WEBSOCKET));

        userClient.drainPushes();
        emailSender.clear();

        // Chạy auto-complete trước
        assertTrue(scheduler.runAutoCompleteCycle() >= 1);

        Event afterComplete = eventDao.findById(savedEvent.getId(), userId).orElseThrow();
        assertEquals(EventStatus.COMPLETED, afterComplete.getStatus());

        List<EventReminder> afterRems = reminderDao.findByEventId(savedEvent.getId());
        assertEquals(1, afterRems.size());
        assertEquals(ReminderStatus.CANCELLED, afterRems.get(0).getStatus());

        JsonObject completedPush = userClient.awaitPush("EVENT_CHANGED", 3000);
        assertNotNull(completedPush);
        assertEquals("COMPLETED", completedPush.getAsJsonObject("data").get("changeType").getAsString());

        // Chạy scan nhắc nhở sau đó -> tuyệt đối không bắn báo thức cũ của sự kiện đã COMPLETED!
        scheduler.runReminderScanCycle();
        assertNull(userClient.awaitPush("REMINDER_TRIGGERED", 400));
    }
}
