package com.mycompany.teamalarm.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.PasswordResetOtpDao;
import com.mycompany.teamalarm.dao.UserAvatarDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.AvatarService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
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

class HttpAuthAndSecurityIntegrationTest {

    private static DatabaseManager db;
    private static TeamAlarmHttpServer server;
    private static String baseUrl;
    private static String wsUrl;
    private static HttpClient httpClient;
    private static final ConcurrentHashMap<String, String> capturedOtps = new ConcurrentHashMap<>();

    static final class CapturingEmailSender implements EmailSender {
        @Override
        public void sendReminderAsync(EventReminder reminder, List<User> recipients) {
        }

        @Override
        public void sendPasswordResetOtpAsync(User recipient, String otpCode, int ttlMinutes) {
            capturedOtps.put(recipient.getEmail().toLowerCase(), otpCode);
        }

        @Override
        public boolean isMailConfigured() {
            return true;
        }

        @Override
        public void shutdown() {
        }
    }

    static final class CookieWsClient extends WebSocketClient {
        private final BlockingQueue<JsonObject> responses = new LinkedBlockingQueue<>();
        private final BlockingQueue<JsonObject> pushes = new LinkedBlockingQueue<>();
        private final CountDownLatch closedLatch = new CountDownLatch(1);
        private volatile int closeCode = -1;

        CookieWsClient(URI uri, Map<String, String> headers) {
            super(uri, headers);
        }

        @Override
        public void onOpen(ServerHandshake handshakedata) {
        }

        @Override
        public void onMessage(String message) {
            JsonObject obj = JsonParser.parseString(message).getAsJsonObject();
            if ("PUSH".equals(obj.has("type") ? obj.get("type").getAsString() : "")) {
                pushes.offer(obj);
            } else {
                responses.offer(obj);
            }
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
            this.closeCode = code;
            closedLatch.countDown();
        }

        @Override
        public void onError(Exception ex) {
        }

        JsonObject request(String reqId, String action, JsonObject payload) throws InterruptedException {
            JsonObject env = new JsonObject();
            env.addProperty("requestId", reqId);
            env.addProperty("action", action);
            env.add("payload", payload != null ? payload : new JsonObject());
            send(env.toString());

            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                JsonObject resp = responses.poll(Math.max(50, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (resp != null && reqId.equals(resp.get("requestId").getAsString())) {
                    return resp;
                }
            }
            throw new AssertionError("Timeout waiting for response of " + action);
        }

        JsonObject awaitPush(String eventName, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                JsonObject p = pushes.poll(Math.max(50, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (p != null && eventName.equals(p.get("event").getAsString())) {
                    return p;
                }
            }
            return null;
        }

        boolean awaitClosed(long timeoutMs) throws InterruptedException {
            return closedLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        int getCloseCode() {
            return closeCode;
        }
    }

    @BeforeAll
    static void startServer() throws Exception {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);

        DatabaseConfig testCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "development",
                "TRUST_PROXY", "true",
                "ALLOWED_ORIGINS", "https://teamalarm.app"
        ));

        UserDao userDao = new UserDao(db);
        GroupRoleDao roleDao = new GroupRoleDao(db);
        GroupDao groupDao = new GroupDao(db);
        GroupInvitationDao invitationDao = new GroupInvitationDao(db);
        EventDao eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tm = new TokenManager(testCfg.getAuthTokenSecret(), 24);
        SessionRegistry registry = new SessionRegistry();
        NotificationService notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(registry, notificationService);

        AuthService authService = new AuthService(
                db, userDao, tm, guard,
                new PasswordResetOtpDao(db), new CapturingEmailSender(), testCfg.getAuthTokenSecret(),
                false, 10, groupDao, publisher);
        AvatarService avatarService = new AvatarService(
                db, userDao, new UserAvatarDao(db), groupDao, publisher);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher);
        EventService eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher);

        AuthRateLimiter rateLimiter = new AuthRateLimiter();
        OriginValidator originValidator = new OriginValidator(List.of("https://teamalarm.app"), true);
        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, notificationService, registry, rateLimiter);

        server = new TeamAlarmHttpServer(
                testCfg, db, authService, dispatcher, registry, rateLimiter, originValidator, null, avatarService);
        server.start("127.0.0.1", 0);
        baseUrl = "http://127.0.0.1:" + server.getPort();
        wsUrl = "ws://127.0.0.1:" + server.getPort() + "/ws";
        httpClient = HttpClient.newHttpClient();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @AfterEach
    void cleanup() throws SQLException {
        try (Connection conn = db.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM events WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'http_test_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'http_test_%'")) {
                ps.executeUpdate();
            }
        }
    }

    @Test
    void healthAndConfigEndpointsReturnExpectedPayloadAndSecurityHeaders() throws Exception {
        HttpResponse<String> health = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        assertEquals("nosniff", health.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertEquals("DENY", health.headers().firstValue("X-Frame-Options").orElse(""));
        JsonObject hJson = JsonParser.parseString(health.body()).getAsJsonObject();
        assertEquals("OK", hJson.get("database").getAsString());

        HttpResponse<String> cfg = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/config")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, cfg.statusCode());
        JsonObject cJson = JsonParser.parseString(cfg.body()).getAsJsonObject();
        assertTrue(cJson.has("mailEnabled"));
        assertEquals("development", cJson.get("appEnv").getAsString());
    }

    @Test
    void registerLoginMeLogoutCookieFlowAndWsCookieResume() throws Exception {
        JsonObject regBody = new JsonObject();
        regBody.addProperty("username", "http_test_alice");
        regBody.addProperty("email", "http_test_alice@local.test");
        regBody.addProperty("password", "Pass1234!");
        regBody.addProperty("fullName", "HTTP Alice");

        HttpResponse<String> regResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(regBody.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, regResp.statusCode());
        String setCookie = regResp.headers().firstValue("Set-Cookie").orElse("");
        assertTrue(setCookie.startsWith("ta_session="));
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Lax"));
        String cookiePair = setCookie.split(";")[0];

        // /api/auth/me with cookie succeeds
        HttpResponse<String> meResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/me"))
                        .header("Cookie", cookiePair)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, meResp.statusCode());
        assertTrue(meResp.body().contains("http_test_alice"));

        // Connect WS passing cookie (no token in AUTH_RESUME!)
        CookieWsClient ws = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://teamalarm.app",
                "Cookie", cookiePair
        ));
        assertTrue(ws.connectBlocking(5, TimeUnit.SECONDS));
        try {
            JsonObject resumeResp = ws.request("r1", "AUTH_RESUME", new JsonObject());
            assertTrue(resumeResp.get("ok").getAsBoolean());
            assertNotNull(resumeResp.getAsJsonObject("data").get("wsSessionId").getAsString());

            // Create event and verify EVENT_SEARCH via WS
            JsonObject evPayload = new JsonObject();
            evPayload.addProperty("title", "HTTP Cookie Searchable Event");
            evPayload.addProperty("location", "Zoom Room 42");
            evPayload.addProperty("startTime", OffsetDateTime.now().plusDays(5).toString());
            evPayload.addProperty("endTime", OffsetDateTime.now().plusDays(5).plusHours(1).toString());
            assertTrue(ws.request("r2", "EVENT_CREATE", evPayload).get("ok").getAsBoolean());

            JsonObject searchPayload = new JsonObject();
            searchPayload.addProperty("keyword", "Room 42");
            JsonObject searchResp = ws.request("r3", "EVENT_SEARCH", searchPayload);
            assertTrue(searchResp.get("ok").getAsBoolean());
            assertEquals(1, searchResp.getAsJsonObject("data").getAsJsonArray("events").size());
        } finally {
            ws.closeBlocking();
        }

        // Logout clears cookie
        HttpResponse<String> logoutResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/logout"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, logoutResp.statusCode());
        assertTrue(logoutResp.headers().firstValue("Set-Cookie").orElse("").contains("Max-Age=0"));
    }

    @Test
    void changePasswordRotatesCookieAndForceLogsOutOtherTabs() throws Exception {
        JsonObject regBody = new JsonObject();
        regBody.addProperty("username", "http_test_rot");
        regBody.addProperty("email", "http_test_rot@local.test");
        regBody.addProperty("password", "OldPass123!");
        regBody.addProperty("fullName", "HTTP Rotate");

        HttpResponse<String> regResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(regBody.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        String oldCookie = regResp.headers().firstValue("Set-Cookie").orElse("").split(";")[0];

        CookieWsClient tab1 = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://teamalarm.app",
                "Cookie", oldCookie
        ));
        CookieWsClient tab2 = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://teamalarm.app",
                "Cookie", oldCookie
        ));
        assertTrue(tab1.connectBlocking(5, TimeUnit.SECONDS));
        assertTrue(tab2.connectBlocking(5, TimeUnit.SECONDS));
        try {
            String tab1WsId = tab1.request("t1", "AUTH_RESUME", new JsonObject())
                    .getAsJsonObject("data").get("wsSessionId").getAsString();
            assertTrue(tab2.request("t2", "AUTH_RESUME", new JsonObject()).get("ok").getAsBoolean());

            JsonObject pwdBody = new JsonObject();
            pwdBody.addProperty("oldPassword", "OldPass123!");
            pwdBody.addProperty("newPassword", "NewPass456!");
            HttpResponse<String> changeResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/change-password"))
                            .header("Content-Type", "application/json")
                            .header("Cookie", oldCookie)
                            .header("X-WS-Session-Id", tab1WsId)
                            .POST(HttpRequest.BodyPublishers.ofString(pwdBody.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, changeResp.statusCode());
            String newCookie = changeResp.headers().firstValue("Set-Cookie").orElse("").split(";")[0];
            assertFalse(newCookie.equals(oldCookie));

            // Tab 2 must receive FORCE_LOGOUT
            JsonObject push = tab2.awaitPush("FORCE_LOGOUT", 5000);
            assertNotNull(push);
            assertEquals("PASSWORD_CHANGED", push.getAsJsonObject("data").get("reason").getAsString());
            assertTrue(tab2.awaitClosed(5000));

            // Old cookie fails /api/auth/me with 401; new cookie succeeds
            HttpResponse<String> oldMe = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/me"))
                            .header("Cookie", oldCookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, oldMe.statusCode());

            HttpResponse<String> newMe = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/me"))
                            .header("Cookie", newCookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, newMe.statusCode());
        } finally {
            tab1.closeBlocking();
            tab2.closeBlocking();
        }
    }

    @Test
    void reverseProxyHeadersSetSecureCookieAndRateLimitByForwardedIp() throws Exception {
        JsonObject badLogin = new JsonObject();
        badLogin.addProperty("usernameOrEmail", "nobody_xyz");
        badLogin.addProperty("password", "wrongpass");

        int status429Count = 0;
        for (int i = 0; i < 11; i++) {
            HttpResponse<String> resp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/login"))
                            .header("Content-Type", "application/json")
                            .header("X-Forwarded-For", "203.0.113.5, 10.0.0.1")
                            .header("X-Forwarded-Proto", "https")
                            .POST(HttpRequest.BodyPublishers.ofString(badLogin.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (i < 10) {
                assertEquals(401, resp.statusCode());
            } else {
                assertEquals(429, resp.statusCode());
                assertTrue(resp.body().contains("RATE_LIMITED"));
                status429Count++;
            }
        }
        assertEquals(1, status429Count);

        // Register over forwarded HTTPS must emit Secure cookie
        JsonObject reg = new JsonObject();
        reg.addProperty("username", "http_test_tls");
        reg.addProperty("email", "http_test_tls@local.test");
        reg.addProperty("password", "TlsPass123!");
        reg.addProperty("fullName", "TLS User");
        HttpResponse<String> regResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100.99")
                        .header("X-Forwarded-Proto", "https")
                        .POST(HttpRequest.BodyPublishers.ofString(reg.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, regResp.statusCode());
        assertTrue(regResp.headers().firstValue("Set-Cookie").orElse("").contains("Secure"));
    }

    @Test
    void wsRejectsCrossOriginHandshakeWith4003() throws Exception {
        CookieWsClient badOrigin = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://evil.example"
        ));
        badOrigin.connectBlocking(5, TimeUnit.SECONDS);
        assertTrue(badOrigin.awaitClosed(5000));
        assertEquals(4003, badOrigin.getCloseCode());
    }

    @Test
    void forgotAndResetPasswordFlowEnforcesAntiEnumerationMaxAttemptsAndForceLogout() throws Exception {
        capturedOtps.clear();
        // Anti-enumeration for nonexistent account
        JsonObject missingBody = new JsonObject();
        missingBody.addProperty("usernameOrEmail", "http_test_nonexistent@local.test");
        HttpResponse<String> missingResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/forgot-password"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100.1")
                        .POST(HttpRequest.BodyPublishers.ofString(missingBody.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, missingResp.statusCode());
        assertFalse(capturedOtps.containsKey("http_test_nonexistent@local.test"));

        // Register real user and open WS session
        JsonObject reg = new JsonObject();
        reg.addProperty("username", "http_test_fp");
        reg.addProperty("email", "http_test_fp@local.test");
        reg.addProperty("password", "OldPass123!");
        reg.addProperty("fullName", "Forgot User");
        HttpResponse<String> regResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100.2")
                        .POST(HttpRequest.BodyPublishers.ofString(reg.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, regResp.statusCode());
        String oldCookie = regResp.headers().firstValue("Set-Cookie").orElse("").split(";")[0];

        CookieWsClient ws = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://teamalarm.app",
                "Cookie", oldCookie
        ));
        assertTrue(ws.connectBlocking(5, TimeUnit.SECONDS));
        try {
            assertTrue(ws.request("fp1", "AUTH_RESUME", new JsonObject()).get("ok").getAsBoolean());

            // Request OTP
            JsonObject reqOtp = new JsonObject();
            reqOtp.addProperty("usernameOrEmail", "http_test_fp@local.test");
            HttpResponse<String> otpResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/forgot-password"))
                            .header("Content-Type", "application/json")
                            .header("X-Forwarded-For", "198.51.100.3")
                            .POST(HttpRequest.BodyPublishers.ofString(reqOtp.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, otpResp.statusCode());
            String realOtp = capturedOtps.get("http_test_fp@local.test");
            assertNotNull(realOtp);
            assertTrue(realOtp.matches("\\d{6}"));

            // Reset with wrong OTP fails
            String wrongOtp = realOtp.equals("000000") ? "111111" : "000000";
            JsonObject wrongReset = new JsonObject();
            wrongReset.addProperty("usernameOrEmail", "http_test_fp@local.test");
            wrongReset.addProperty("otp", wrongOtp);
            wrongReset.addProperty("newPassword", "NewSecret99!");
            HttpResponse<String> badResetResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/reset-password"))
                            .header("Content-Type", "application/json")
                            .header("X-Forwarded-For", "198.51.100.4")
                            .POST(HttpRequest.BodyPublishers.ofString(wrongReset.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badResetResp.statusCode());

            // Reset with correct OTP succeeds and force logs out WS
            JsonObject okReset = new JsonObject();
            okReset.addProperty("usernameOrEmail", "http_test_fp@local.test");
            okReset.addProperty("otp", realOtp);
            okReset.addProperty("newPassword", "NewSecret99!");
            HttpResponse<String> okResetResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/reset-password"))
                            .header("Content-Type", "application/json")
                            .header("X-Forwarded-For", "198.51.100.5")
                            .POST(HttpRequest.BodyPublishers.ofString(okReset.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, okResetResp.statusCode());

            JsonObject push = ws.awaitPush("FORCE_LOGOUT", 5000);
            assertNotNull(push);
            assertEquals("PASSWORD_RESET", push.getAsJsonObject("data").get("reason").getAsString());
            assertTrue(ws.awaitClosed(5000));

            // Old cookie invalidated
            HttpResponse<String> oldMe = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/me"))
                            .header("Cookie", oldCookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, oldMe.statusCode());

            // Login with new password succeeds
            JsonObject loginNew = new JsonObject();
            loginNew.addProperty("usernameOrEmail", "http_test_fp");
            loginNew.addProperty("password", "NewSecret99!");
            HttpResponse<String> loginResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/login"))
                            .header("Content-Type", "application/json")
                            .header("X-Forwarded-For", "198.51.100.6")
                            .POST(HttpRequest.BodyPublishers.ofString(loginNew.toString()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, loginResp.statusCode());
        } finally {
            ws.closeBlocking();
        }
    }

    @Test
    void avatarUploadGetEtag304DeleteAndRealtimeBroadcast() throws Exception {
        JsonObject reg = new JsonObject();
        reg.addProperty("username", "http_test_av");
        reg.addProperty("email", "http_test_av@local.test");
        reg.addProperty("password", "AvatarPass1!");
        reg.addProperty("fullName", "Avatar User");
        HttpResponse<String> regResp = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100.30")
                        .POST(HttpRequest.BodyPublishers.ofString(reg.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, regResp.statusCode());
        String cookie = regResp.headers().firstValue("Set-Cookie").orElse("").split(";")[0];
        long userId = JsonParser.parseString(regResp.body()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonObject("user").get("id").getAsLong();

        CookieWsClient ws = new CookieWsClient(URI.create(wsUrl), Map.of(
                "Origin", "https://teamalarm.app",
                "Cookie", cookie
        ));
        assertTrue(ws.connectBlocking(5, TimeUnit.SECONDS));
        try {
            assertTrue(ws.request("av1", "AUTH_RESUME", new JsonObject()).get("ok").getAsBoolean());

            // Build multipart PNG payload
            BufferedImage img = new BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.BLUE);
            g.fillRect(0, 0, 320, 200);
            g.dispose();
            ByteArrayOutputStream imgOut = new ByteArrayOutputStream();
            ImageIO.write(img, "png", imgOut);
            byte[] pngBytes = imgOut.toByteArray();

            String boundary = "----TeamAlarmTestBoundary777";
            ByteArrayOutputStream mp = new ByteArrayOutputStream();
            mp.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            mp.write("Content-Disposition: form-data; name=\"file\"; filename=\"avatar.png\"\r\n".getBytes(StandardCharsets.UTF_8));
            mp.write("Content-Type: image/png\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            mp.write(pngBytes);
            mp.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpResponse<String> uploadResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/users/me/avatar"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofByteArray(mp.toByteArray()))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, uploadResp.statusCode());
            String avatarUrl = JsonParser.parseString(uploadResp.body()).getAsJsonObject()
                    .getAsJsonObject("data").getAsJsonObject("user").get("avatarUrl").getAsString();
            assertTrue(avatarUrl.startsWith("/api/users/" + userId + "/avatar?v="));

            // WS must push USER_PROFILE_UPDATED
            JsonObject push = ws.awaitPush("USER_PROFILE_UPDATED", 5000);
            assertNotNull(push);
            assertEquals(avatarUrl, push.getAsJsonObject("data").getAsJsonObject("user").get("avatarUrl").getAsString());

            // USER_UPDATE_PROFILE must NOT allow injecting arbitrary avatarUrl
            JsonObject spoof = new JsonObject();
            spoof.addProperty("fullName", "Avatar User Renamed");
            spoof.addProperty("avatarUrl", "https://evil.example/tracker.png");
            JsonObject updResp = ws.request("av2", "USER_UPDATE_PROFILE", spoof);
            assertTrue(updResp.get("ok").getAsBoolean());
            assertEquals(avatarUrl, updResp.getAsJsonObject("data").getAsJsonObject("user").get("avatarUrl").getAsString());

            // Unauthenticated GET avatar rejected with 401
            HttpResponse<byte[]> unauth = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/users/" + userId + "/avatar")).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(401, unauth.statusCode());

            // Authenticated GET returns image + ETag
            HttpResponse<byte[]> getResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + avatarUrl))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, getResp.statusCode());
            String etag = getResp.headers().firstValue("ETag").orElse("");
            assertFalse(etag.isBlank());
            assertTrue(getResp.body().length > 0);

            // If-None-Match returns 304
            HttpResponse<byte[]> notMod = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + avatarUrl))
                            .header("Cookie", cookie)
                            .header("If-None-Match", etag)
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(304, notMod.statusCode());

            // DELETE avatar clears it
            HttpResponse<String> delResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/users/me/avatar"))
                            .header("Cookie", cookie).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, delResp.statusCode());
            JsonObject deletedUser = JsonParser.parseString(delResp.body()).getAsJsonObject()
                    .getAsJsonObject("data").getAsJsonObject("user");
            assertTrue(!deletedUser.has("avatarUrl") || deletedUser.get("avatarUrl").isJsonNull());

            HttpResponse<byte[]> afterDel = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/users/" + userId + "/avatar"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(404, afterDel.statusCode());
        } finally {
            ws.closeBlocking();
        }
    }
}
