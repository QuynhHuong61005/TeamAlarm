package com.mycompany.teamalarm.ws;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.web.TeamAlarmHttpServer;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import java.net.InetSocketAddress;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử tích hợp End-to-End cho Giai đoạn 4 bằng WebSocketServer và WebSocketClient thật.
 * Mọi user test dùng tiền tố "ws_test_" và được dọn sạch trong @AfterEach.
 */
class WebSocketIntegrationTest {

    private static DatabaseManager db;
    private static NotificationService notificationService;
    private static TeamAlarmHttpServer server;
    private static URI serverUri;

    private final List<TestWsClient> openedClients = new ArrayList<>();

    static final class TestWsClient extends WebSocketClient {
        private final AtomicInteger seq = new AtomicInteger(1);
        private final BlockingQueue<JsonObject> responses = new LinkedBlockingQueue<>();
        private final BlockingQueue<JsonObject> pushes = new LinkedBlockingQueue<>();
        private final CountDownLatch closedLatch = new CountDownLatch(1);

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
            closedLatch.countDown();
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
                throw new AssertionError("Hết thời gian chờ RESPONSE cho action=" + action + " (requestId=" + reqId + ")");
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

        boolean awaitClosed(long timeoutMs) throws InterruptedException {
            return closedLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    @BeforeAll
    static void startServer() throws Exception {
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

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tokenManager = new TokenManager(
                db.getConfig().getAuthTokenSecret(),
                db.getConfig().getAuthTokenTtlHours());

        SessionRegistry sessionRegistry = new SessionRegistry();
        notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(sessionRegistry, notificationService);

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
        assertTrue(server.getPort() > 0, "Javalin server phải khởi động trên cổng hợp lệ");
        serverUri = new URI("ws://127.0.0.1:" + server.getPort() + "/ws");
    }

    @AfterAll
    static void stopServer() {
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

        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM events
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ws_test_%')
                           OR group_id IN (SELECT id FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ws_test_%'))
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        DELETE FROM groups
                        WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ws_test_%')
                        """)) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'ws_test_%'")) {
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
        assertTrue(c.connectBlocking(5, TimeUnit.SECONDS), "Phải kết nối được tới WebSocket Server");
        openedClients.add(c);
        return c;
    }

    private static JsonObject registerUser(TestWsClient client, String username, String fullName) throws InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("username", username);
        p.addProperty("email", username + "@ws.local");
        p.addProperty("password", "Pass123");
        p.addProperty("fullName", fullName);
        JsonObject resp = client.request("AUTH_REGISTER", p);
        assertTrue(resp.get("ok").getAsBoolean(), () -> "AUTH_REGISTER thất bại: " + resp);
        return resp.getAsJsonObject("data");
    }

    @Test
    void testUnauthenticatedRejectionPingAndAuthFlow() throws InterruptedException {
        TestWsClient client = connectClient();

        // Chưa đăng nhập gọi GROUP_LIST -> UNAUTHORIZED
        JsonObject unauth = client.request("GROUP_LIST", new JsonObject());
        assertFalse(unauth.get("ok").getAsBoolean());
        assertEquals("UNAUTHORIZED", unauth.getAsJsonObject("error").get("code").getAsString());

        // PING không cần đăng nhập -> pong = true
        JsonObject ping = client.request("PING", new JsonObject());
        assertTrue(ping.get("ok").getAsBoolean());
        assertTrue(ping.getAsJsonObject("data").get("pong").getAsBoolean());

        // Đăng ký thành công -> nhận token & user
        JsonObject authData = registerUser(client, "ws_test_auth1", "WS User Auth");
        assertNotNull(authData.get("token").getAsString());

        // Đã đăng nhập -> GROUP_LIST ok
        assertTrue(client.request("GROUP_LIST", new JsonObject()).get("ok").getAsBoolean());

        // Đăng xuất -> gọi lại GROUP_LIST bị UNAUTHORIZED
        assertTrue(client.request("AUTH_LOGOUT", new JsonObject()).get("ok").getAsBoolean());
        JsonObject afterLogout = client.request("GROUP_LIST", new JsonObject());
        assertFalse(afterLogout.get("ok").getAsBoolean());
        assertEquals("UNAUTHORIZED", afterLogout.getAsJsonObject("error").get("code").getAsString());
    }

    @Test
    void testRealtimeEventSyncAndDeliveredNotificationAcrossClients() throws InterruptedException {
        TestWsClient alice = connectClient();
        TestWsClient bob = connectClient();

        registerUser(alice, "ws_test_alice_rt", "Alice Realtime");
        JsonObject bobAuth = registerUser(bob, "ws_test_bob_rt", "Bob Realtime");
        long bobId = bobAuth.getAsJsonObject("user").get("id").getAsLong();

        // Alice tạo nhóm và mời Bob (EDITOR)
        JsonObject grpPayload = new JsonObject();
        grpPayload.addProperty("name", "Nhóm WS Realtime");
        long groupId = alice.request("GROUP_CREATE", grpPayload)
                .getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();

        JsonObject invPayload = new JsonObject();
        invPayload.addProperty("groupId", groupId);
        invPayload.addProperty("targetUsernameOrEmail", "ws_test_bob_rt");
        invPayload.addProperty("intendedRole", "EDITOR");
        long invId = alice.request("GROUP_INVITE", invPayload)
                .getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();

        JsonObject invPush = bob.awaitPush("NOTIFICATION_NEW", 3000);
        assertNotNull(invPush, "Bob đang online phải nhận ngay NOTIFICATION_NEW lời mời nhóm");

        JsonObject accPayload = new JsonObject();
        accPayload.addProperty("invitationId", invId);
        assertTrue(bob.request("GROUP_INVITE_ACCEPT", accPayload).get("ok").getAsBoolean());

        // Alice tạo sự kiện nhóm
        OffsetDateTime start = OffsetDateTime.now().plusHours(2);
        JsonObject evCreate = new JsonObject();
        evCreate.addProperty("groupId", groupId);
        evCreate.addProperty("title", "Họp Demo WebSocket");
        evCreate.addProperty("startTime", start.toString());
        evCreate.addProperty("endTime", start.plusHours(1).toString());
        JsonObject createdResp = alice.request("EVENT_CREATE", evCreate);
        assertTrue(createdResp.get("ok").getAsBoolean());
        long eventId = createdResp.getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

        JsonObject bobCreatedPush = bob.awaitPush("EVENT_CHANGED", 3000);
        assertNotNull(bobCreatedPush);
        assertEquals("CREATED", bobCreatedPush.getAsJsonObject("data").get("changeType").getAsString());

        JsonObject bobEventNotif = bob.awaitPush("NOTIFICATION_NEW", 3000);
        assertNotNull(bobEventNotif);

        // Kiểm tra DB: mọi thông báo của Bob đã được tự động đánh dấu is_delivered = TRUE
        assertTrue(notificationService.getUndelivered(bobId).isEmpty());

        // Alice sửa sự kiện -> Bob nhận UPDATED
        JsonObject evUpdate = new JsonObject();
        evUpdate.addProperty("id", eventId);
        evUpdate.addProperty("expectedVersion", 1L);
        evUpdate.addProperty("title", "Họp Demo WebSocket (v2)");
        evUpdate.addProperty("startTime", start.toString());
        evUpdate.addProperty("endTime", start.plusHours(1).toString());
        JsonObject updatedResp = alice.request("EVENT_UPDATE", evUpdate);
        assertTrue(updatedResp.get("ok").getAsBoolean());
        assertEquals(2L, updatedResp.getAsJsonObject("data").getAsJsonObject("event").get("version").getAsLong());

        JsonObject bobUpdatedPush = bob.awaitPush("EVENT_CHANGED", 3000);
        assertNotNull(bobUpdatedPush);
        assertEquals("UPDATED", bobUpdatedPush.getAsJsonObject("data").get("changeType").getAsString());

        // Kiểm tra Optimistic Locking qua WebSocket (gửi version cũ = 1) -> VERSION_CONFLICT kèm details.actualVersion
        evUpdate.addProperty("expectedVersion", 1L);
        JsonObject conflictResp = alice.request("EVENT_UPDATE", evUpdate);
        assertFalse(conflictResp.get("ok").getAsBoolean());
        assertEquals("VERSION_CONFLICT", conflictResp.getAsJsonObject("error").get("code").getAsString());
        assertEquals(2, conflictResp.getAsJsonObject("error").getAsJsonObject("details").get("actualVersion").getAsInt());
    }

    @Test
    void testOfflineCatchUpAndDeltaSyncOnResume() throws InterruptedException {
        TestWsClient alice = connectClient();
        TestWsClient carol = connectClient();

        registerUser(alice, "ws_test_alice_off", "Alice Sync");
        JsonObject carolAuth = registerUser(carol, "ws_test_carol_off", "Carol Offline");
        String carolToken = carolAuth.get("token").getAsString();
        long carolId = carolAuth.getAsJsonObject("user").get("id").getAsLong();

        JsonObject grpPayload = new JsonObject();
        grpPayload.addProperty("name", "Nhóm Offline Sync");
        long groupId = alice.request("GROUP_CREATE", grpPayload)
                .getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();

        JsonObject invPayload = new JsonObject();
        invPayload.addProperty("groupId", groupId);
        invPayload.addProperty("targetUsernameOrEmail", "ws_test_carol_off");
        invPayload.addProperty("intendedRole", "VIEWER");
        long invId = alice.request("GROUP_INVITE", invPayload)
                .getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();

        JsonObject accPayload = new JsonObject();
        accPayload.addProperty("invitationId", invId);
        assertTrue(carol.request("GROUP_INVITE_ACCEPT", accPayload).get("ok").getAsBoolean());

        String lastSyncAt = OffsetDateTime.now().minusSeconds(1).toString();

        // Carol ngắt kết nối (offline)
        carol.closeBlocking();
        assertTrue(carol.awaitClosed(3000));

        // Trong lúc Carol offline: Alice tạo lịch rồi hủy mềm lịch đó
        OffsetDateTime start = OffsetDateTime.now().plusHours(3);
        JsonObject evCreate = new JsonObject();
        evCreate.addProperty("groupId", groupId);
        evCreate.addProperty("title", "Lịch Lúc Carol Offline");
        evCreate.addProperty("startTime", start.toString());
        evCreate.addProperty("endTime", start.plusHours(1).toString());
        long eventId = alice.request("EVENT_CREATE", evCreate)
                .getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

        JsonObject evCancel = new JsonObject();
        evCancel.addProperty("eventId", eventId);
        evCancel.addProperty("expectedVersion", 1L);
        assertTrue(alice.request("EVENT_CANCEL", evCancel).get("ok").getAsBoolean());

        // Carol còn thông báo chưa gửi trong DB
        assertTrue(notificationService.getUndelivered(carolId).size() >= 2);

        // Carol kết nối lại và gửi AUTH_RESUME kèm lastSyncAt
        TestWsClient carolBack = connectClient();
        JsonObject resume = new JsonObject();
        resume.addProperty("token", carolToken);
        resume.addProperty("lastSyncAt", lastSyncAt);
        JsonObject resumeResp = carolBack.request("AUTH_RESUME", resume);
        assertTrue(resumeResp.get("ok").getAsBoolean());

        JsonObject data = resumeResp.getAsJsonObject("data");
        assertTrue(data.getAsJsonArray("undeliveredNotifications").size() >= 2);

        JsonArray delta = data.getAsJsonArray("deltaEvents");
        boolean foundCancelled = false;
        for (JsonElement el : delta) {
            JsonObject ev = el.getAsJsonObject();
            if (ev.get("id").getAsLong() == eventId && "CANCELLED".equals(ev.get("status").getAsString())) {
                foundCancelled = true;
            }
        }
        assertTrue(foundCancelled, "Delta sync phải trả về cả sự kiện đã CANCELLED lúc Carol offline");
        assertTrue(notificationService.getUndelivered(carolId).isEmpty(), "Sau AUTH_RESUME phải đánh dấu is_delivered=TRUE");
    }

    @Test
    void testMultiTabPresenceAndImmediateForceLogout() throws InterruptedException {
        TestWsClient alice = connectClient();
        TestWsClient bobTab1 = connectClient();

        registerUser(alice, "ws_test_alice_pr", "Alice Presence");
        JsonObject bobAuth = registerUser(bobTab1, "ws_test_bob_pr", "Bob MultiTab");
        long bobId = bobAuth.getAsJsonObject("user").get("id").getAsLong();
        String bobToken = bobAuth.get("token").getAsString();

        JsonObject grpPayload = new JsonObject();
        grpPayload.addProperty("name", "Nhóm Presence Test");
        long groupId = alice.request("GROUP_CREATE", grpPayload)
                .getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();

        JsonObject invPayload = new JsonObject();
        invPayload.addProperty("groupId", groupId);
        invPayload.addProperty("targetUsernameOrEmail", "ws_test_bob_pr");
        invPayload.addProperty("intendedRole", "EDITOR");
        long invId = alice.request("GROUP_INVITE", invPayload)
                .getAsJsonObject("data").getAsJsonObject("invitation").get("id").getAsLong();

        JsonObject accPayload = new JsonObject();
        accPayload.addProperty("invitationId", invId);
        assertTrue(bobTab1.request("GROUP_INVITE_ACCEPT", accPayload).get("ok").getAsBoolean());

        // Bob mở Tab 2 -> không phát trùng PRESENCE_CHANGED(online=true)
        TestWsClient bobTab2 = connectClient();
        JsonObject resumeTab2 = new JsonObject();
        resumeTab2.addProperty("token", bobToken);
        assertTrue(bobTab2.request("AUTH_RESUME", resumeTab2).get("ok").getAsBoolean());
        assertNull(alice.awaitPush("PRESENCE_CHANGED", 400), "Mở Tab 2 không được phát trùng PRESENCE_CHANGED");

        // GROUP_DETAIL trả danh sách onlineUserIds có Bob
        JsonObject grpDetailReq = new JsonObject();
        grpDetailReq.addProperty("groupId", groupId);
        JsonArray onlineIds = alice.request("GROUP_DETAIL", grpDetailReq)
                .getAsJsonObject("data").getAsJsonArray("onlineUserIds");
        boolean bobListedOnline = false;
        for (JsonElement el : onlineIds) {
            if (el.getAsLong() == bobId) {
                bobListedOnline = true;
            }
        }
        assertTrue(bobListedOnline);

        // Bob đổi mật khẩu trên Tab 1 -> Tab 2 nhận FORCE_LOGOUT(PASSWORD_CHANGED) và bị đóng; Alice CHƯA nhận offline
        JsonObject chPwd = new JsonObject();
        chPwd.addProperty("oldPassword", "Pass123");
        chPwd.addProperty("newPassword", "NewPass456");
        assertTrue(bobTab1.request("AUTH_CHANGE_PASSWORD", chPwd).get("ok").getAsBoolean());

        JsonObject tab2Force = bobTab2.awaitPush("FORCE_LOGOUT", 3000);
        assertNotNull(tab2Force);
        assertEquals("PASSWORD_CHANGED", tab2Force.getAsJsonObject("data").get("reason").getAsString());
        assertTrue(bobTab2.awaitClosed(3000));
        assertNull(alice.awaitPush("PRESENCE_CHANGED", 400), "Tab 1 vẫn online nên chưa được phát offline");

        // SUPER_ADMIN ('alice' mẫu) khóa Bob -> Tab 1 nhận FORCE_LOGOUT(ACCOUNT_LOCKED) và bị đóng -> Alice nhận offline!
        TestWsClient superAdmin = connectClient();
        JsonObject adminLogin = new JsonObject();
        adminLogin.addProperty("usernameOrEmail", "alice");
        adminLogin.addProperty("password", "123456");
        assertTrue(superAdmin.request("AUTH_LOGIN", adminLogin).get("ok").getAsBoolean());

        JsonObject lockReq = new JsonObject();
        lockReq.addProperty("targetUserId", bobId);
        lockReq.addProperty("status", "LOCKED");
        assertTrue(superAdmin.request("ADMIN_SET_USER_STATUS", lockReq).get("ok").getAsBoolean());

        JsonObject tab1Force = bobTab1.awaitPush("FORCE_LOGOUT", 3000);
        assertNotNull(tab1Force);
        assertEquals("ACCOUNT_LOCKED", tab1Force.getAsJsonObject("data").get("reason").getAsString());
        assertTrue(bobTab1.awaitClosed(3000));

        JsonObject offlinePush = alice.awaitPush("PRESENCE_CHANGED", 3000);
        assertNotNull(offlinePush, "Khi tab cuối của Bob bị khóa & đóng, Alice phải nhận PRESENCE_CHANGED(online=false)");
        assertEquals(bobId, offlinePush.getAsJsonObject("data").get("userId").getAsLong());
        assertFalse(offlinePush.getAsJsonObject("data").get("online").getAsBoolean());
    }
}
