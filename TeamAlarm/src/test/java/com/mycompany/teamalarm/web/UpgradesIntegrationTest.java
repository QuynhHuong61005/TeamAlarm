package com.mycompany.teamalarm.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mycompany.teamalarm.ai.GeminiClient;
import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupInviteLinkDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.UserCalendarFeedDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.dao.UserPreferencesDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.security.AiRateLimiter;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.service.AiAssistantService;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.CalendarIcsService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.GroupInviteLinkService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.service.UserPreferenceService;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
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
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradesIntegrationTest {

    private static DatabaseManager db;
    private static TeamAlarmHttpServer server;
    private static String baseUrl;
    private static String wsUrl;
    private static HttpClient httpClient;
    private static long ownerGroupMemberId;

    static final class StubGeminiClient implements GeminiClient {
        @Override
        public JsonObject generateStructuredJson(String systemInstruction, String userContent, JsonObject responseSchema) {
            JsonObject out = new JsonObject();
            if (systemInstruction.contains("checklist")) {
                JsonArray arr = new JsonArray();
                arr.add("Bước trùng lặp");
                arr.add("Chuẩn bị slide demo");
                arr.add("Kiểm thử trước buổi báo cáo");
                out.add("items", arr);
                return out;
            }
            if (systemInstruction.contains("Action Items")) {
                JsonArray arr = new JsonArray();
                JsonObject valid = new JsonObject();
                valid.addProperty("title", "Hoàn thiện tài liệu API");
                valid.addProperty("priority", "HIGH");
                valid.addProperty("suggestedAssigneeId", ownerGroupMemberId);
                arr.add(valid);
                JsonObject outsider = new JsonObject();
                outsider.addProperty("title", "Review bảo mật");
                outsider.addProperty("priority", "MEDIUM");
                outsider.addProperty("suggestedAssigneeId", 99999999L);
                arr.add(outsider);
                out.add("items", arr);
                return out;
            }
            out.addProperty("headline", "Lịch họp gọn gàng");
            out.addProperty("summary", "Bạn nên ưu tiên các việc quá hạn trước.");
            JsonArray p = new JsonArray();
            p.add("Ưu tiên 1");
            out.add("topPriorities", p);
            out.add("warnings", new JsonArray());
            return out;
        }
    }

    @BeforeAll
    static void startServer() throws Exception {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);

        DatabaseConfig cfg = DatabaseConfig.fromSources(new Properties(), Map.of(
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
        TaskDao taskDao = new TaskDao(db);
        AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tm = new TokenManager(cfg.getAuthTokenSecret(), 24);
        SessionRegistry registry = new SessionRegistry();
        NotificationService notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(registry, notificationService);

        AuthService authService = new AuthService(db, userDao, tm, guard);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher);
        EventService eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher, alarmFiringDao, registry);
        GroupInviteLinkService inviteLinkService = new GroupInviteLinkService(
                db, new GroupInviteLinkDao(db), groupDao, participantDao, userDao,
                notificationDao, guard, publisher);
        UserPreferenceService preferenceService = new UserPreferenceService(
                new UserPreferencesDao(db), publisher);
        CalendarIcsService icsService = new CalendarIcsService(
                db, eventDao, reminderDao, groupDao, userDao,
                new UserCalendarFeedDao(db), guard, eventService);
        AiAssistantService aiAssistantService = new AiAssistantService(
                db, eventService, eventDao, taskDao, groupDao, guard,
                new AiRateLimiter(30), new StubGeminiClient(), true);

        AuthRateLimiter rateLimiter = new AuthRateLimiter();
        OriginValidator originValidator = new OriginValidator(List.of("https://teamalarm.app"), true);
        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, notificationService, registry, rateLimiter);
        dispatcher.setGroupInviteLinkService(inviteLinkService);
        dispatcher.setUserPreferenceService(preferenceService);

        server = new TeamAlarmHttpServer(cfg, db, authService, dispatcher, registry, rateLimiter, originValidator);
        server.setUpgradeServices(inviteLinkService, icsService, preferenceService, aiAssistantService);
        server.start("127.0.0.1", 0);
        baseUrl = "http://127.0.0.1:" + server.getPort();
        wsUrl = "ws://127.0.0.1:" + server.getPort() + "/ws";
        httpClient = HttpClient.newHttpClient();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) server.stop();
    }

    @AfterEach
    void cleanup() throws SQLException {
        try (Connection conn = db.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM events WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'upg_test_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'upg_test_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM users WHERE username LIKE 'upg_test_%'")) {
                ps.executeUpdate();
            }
        }
    }

    private record TestUser(long id, String cookie) {
    }

    private TestUser registerUser(String username) throws Exception {
        JsonObject reg = new JsonObject();
        reg.addProperty("username", username);
        reg.addProperty("email", username + "@local.test");
        reg.addProperty("password", "TestPass123!");
        reg.addProperty("fullName", "User " + username);
        HttpResponse<String> r = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/register"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100." + (Math.abs(username.hashCode()) % 200 + 1))
                        .POST(HttpRequest.BodyPublishers.ofString(reg.toString()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, r.statusCode());
        String cookie = r.headers().firstValue("Set-Cookie").orElse("").split(";")[0];
        long id = JsonParser.parseString(r.body()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonObject("user").get("id").getAsLong();
        return new TestUser(id, cookie);
    }

    @Test
    void inviteLinkCreatePreviewJoinMaxUsesAndRevoke() throws Exception {
        TestUser owner = registerUser("upg_test_owner");
        TestUser joiner1 = registerUser("upg_test_j1");
        TestUser joiner2 = registerUser("upg_test_j2");

        HttpAuthAndSecurityIntegrationTest.CookieWsClient ownerWs =
                new HttpAuthAndSecurityIntegrationTest.CookieWsClient(
                        URI.create(wsUrl), Map.of("Origin", "https://teamalarm.app", "Cookie", owner.cookie()));
        assertTrue(ownerWs.connectBlocking(5, TimeUnit.SECONDS));
        try {
            assertTrue(ownerWs.request("o1", "AUTH_RESUME", new JsonObject()).get("ok").getAsBoolean());
            JsonObject gPayload = new JsonObject();
            gPayload.addProperty("name", "Upgrade Group");
            JsonObject gResp = ownerWs.request("o2", "GROUP_CREATE", gPayload);
            assertTrue(gResp.get("ok").getAsBoolean());
            long groupId = gResp.getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();

            // Create invite link with maxUses = 1
            JsonObject lPayload = new JsonObject();
            lPayload.addProperty("groupId", groupId);
            lPayload.addProperty("intendedRole", "EDITOR");
            lPayload.addProperty("maxUses", 1);
            lPayload.addProperty("expiresInHours", 24);
            JsonObject lResp = ownerWs.request("o3", "GROUP_INVITE_LINK_CREATE", lPayload);
            assertTrue(lResp.get("ok").getAsBoolean());
            String code = lResp.getAsJsonObject("data").getAsJsonObject("link").get("code").getAsString();
            long linkId = lResp.getAsJsonObject("data").getAsJsonObject("link").get("id").getAsLong();

            // Public preview (no cookie)
            HttpResponse<String> preview = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/invite-links/" + code)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, preview.statusCode());
            JsonObject prevData = JsonParser.parseString(preview.body()).getAsJsonObject().getAsJsonObject("data");
            assertTrue(prevData.get("valid").getAsBoolean());
            assertEquals("Upgrade Group", prevData.get("groupName").getAsString());

            // joiner1 joins -> succeeds and triggers GROUP_CHANGED
            HttpResponse<String> j1 = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/invite-links/" + code + "/join"))
                            .header("Cookie", joiner1.cookie())
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, j1.statusCode());
            assertFalse(JsonParser.parseString(j1.body()).getAsJsonObject()
                    .getAsJsonObject("data").get("alreadyMember").getAsBoolean());
            assertNotNull(ownerWs.awaitPush("GROUP_CHANGED", 5000));

            // joiner1 re-joins -> alreadyMember=true
            HttpResponse<String> j1Again = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/invite-links/" + code + "/join"))
                            .header("Cookie", joiner1.cookie())
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, j1Again.statusCode());
            assertTrue(JsonParser.parseString(j1Again.body()).getAsJsonObject()
                    .getAsJsonObject("data").get("alreadyMember").getAsBoolean());

            // joiner2 blocked (maxUses=1 exhausted)
            HttpResponse<String> j2 = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/invite-links/" + code + "/join"))
                            .header("Cookie", joiner2.cookie())
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, j2.statusCode());

            // Revoke link
            JsonObject revPayload = new JsonObject();
            revPayload.addProperty("linkId", linkId);
            assertTrue(ownerWs.request("o4", "GROUP_INVITE_LINK_REVOKE", revPayload).get("ok").getAsBoolean());
        } finally {
            ownerWs.closeBlocking();
        }
    }

    @Test
    void calendarIcsExportImportAndSecretFeedLifecycle() throws Exception {
        TestUser u = registerUser("upg_test_ics");
        HttpAuthAndSecurityIntegrationTest.CookieWsClient ws =
                new HttpAuthAndSecurityIntegrationTest.CookieWsClient(
                        URI.create(wsUrl), Map.of("Origin", "https://teamalarm.app", "Cookie", u.cookie()));
        assertTrue(ws.connectBlocking(5, TimeUnit.SECONDS));
        try {
            assertTrue(ws.request("i1", "AUTH_RESUME", new JsonObject()).get("ok").getAsBoolean());
            JsonObject ev = new JsonObject();
            ev.addProperty("title", "ICS Test Meeting");
            ev.addProperty("startTime", OffsetDateTime.now().plusDays(2).toString());
            ev.addProperty("endTime", OffsetDateTime.now().plusDays(2).plusHours(1).toString());
            assertTrue(ws.request("i2", "EVENT_CREATE", ev).get("ok").getAsBoolean());

            // Export .ics
            HttpResponse<String> exp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/calendar/export.ics?scope=PERSONAL"))
                            .header("Cookie", u.cookie()).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, exp.statusCode());
            assertTrue(exp.body().contains("ICS Test Meeting"));

            // Import preview of the exported .ics detects duplicate
            String boundary = "----TeamAlarmIcsTestBoundary";
            String mp = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"cal.ics\"\r\n"
                    + "Content-Type: text/calendar\r\n\r\n"
                    + exp.body()
                    + "\r\n--" + boundary + "--\r\n";
            HttpResponse<String> prev = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/calendar/import/preview"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                            .POST(HttpRequest.BodyPublishers.ofString(mp, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, prev.statusCode());
            assertTrue(JsonParser.parseString(prev.body()).getAsJsonObject()
                    .getAsJsonObject("data").getAsJsonArray("items")
                    .get(0).getAsJsonObject().get("duplicate").getAsBoolean());

            // Create secret feed URL & fetch without cookie
            HttpResponse<String> rot = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/calendar/feed-settings/rotate"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, rot.statusCode());
            String feedPath = JsonParser.parseString(rot.body()).getAsJsonObject()
                    .getAsJsonObject("data").get("feedPath").getAsString();

            HttpResponse<String> feedResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + feedPath)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, feedResp.statusCode());
            assertTrue(feedResp.body().contains("ICS Test Meeting"));

            // Revoke feed -> 404
            HttpResponse<String> revoke = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/calendar/feed-settings"))
                            .header("Cookie", u.cookie()).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, revoke.statusCode());

            HttpResponse<String> afterRevoke = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + feedPath)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, afterRevoke.statusCode());
        } finally {
            ws.closeBlocking();
        }
    }

    @Test
    void preferencesAndAiAssistantEndpointsWorkEndToEnd() throws Exception {
        TestUser u = registerUser("upg_test_ai");
        ownerGroupMemberId = u.id();

        HttpAuthAndSecurityIntegrationTest.CookieWsClient ws =
                new HttpAuthAndSecurityIntegrationTest.CookieWsClient(
                        URI.create(wsUrl), Map.of("Origin", "https://teamalarm.app", "Cookie", u.cookie()));
        assertTrue(ws.connectBlocking(5, TimeUnit.SECONDS));
        try {
            JsonObject resume = ws.request("a1", "AUTH_RESUME", new JsonObject());
            assertTrue(resume.get("ok").getAsBoolean());
            assertTrue(resume.getAsJsonObject("data").has("preferences"));

            // Update preferences -> WS push USER_PREFERENCES_UPDATED
            JsonObject prefBody = new JsonObject();
            prefBody.addProperty("alarmSound", "URGENT");
            prefBody.addProperty("alarmVolume", 65);
            prefBody.addProperty("dndEnabled", true);
            prefBody.addProperty("dndStartTime", "22:30");
            prefBody.addProperty("dndEndTime", "06:45");
            HttpResponse<String> prefResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/users/me/preferences"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "application/json")
                            .PUT(HttpRequest.BodyPublishers.ofString(prefBody.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, prefResp.statusCode());
            JsonObject prefPush = ws.awaitPush("USER_PREFERENCES_UPDATED", 5000);
            assertNotNull(prefPush);
            assertEquals("URGENT", prefPush.getAsJsonObject("data").getAsJsonObject("preferences").get("alarmSound").getAsString());

            // Briefing
            JsonObject briefBody = new JsonObject();
            briefBody.addProperty("range", "TODAY");
            briefBody.addProperty("timezone", "Asia/Ho_Chi_Minh");
            HttpResponse<String> briefResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/ai/briefing"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(briefBody.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, briefResp.statusCode());
            assertEquals("GEMINI", JsonParser.parseString(briefResp.body()).getAsJsonObject()
                    .getAsJsonObject("data").get("source").getAsString());

            // Suggest checklist deduplicates existingItems
            JsonObject clBody = new JsonObject();
            clBody.addProperty("title", "Chuẩn bị báo cáo");
            JsonArray existing = new JsonArray();
            existing.add("Bước trùng lặp");
            clBody.add("existingItems", existing);
            HttpResponse<String> clResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/ai/suggest-checklist"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(clBody.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, clResp.statusCode());
            JsonArray clItems = JsonParser.parseString(clResp.body()).getAsJsonObject()
                    .getAsJsonObject("data").getAsJsonArray("items");
            assertEquals(2, clItems.size());

            // Create group + event then extract action items -> filters out invalid assigneeId
            JsonObject g = new JsonObject();
            g.addProperty("name", "AI Notes Group");
            long gid = ws.request("a2", "GROUP_CREATE", g)
                    .getAsJsonObject("data").getAsJsonObject("group").get("id").getAsLong();
            JsonObject ev = new JsonObject();
            ev.addProperty("groupId", gid);
            ev.addProperty("title", "Họp tổng kết");
            ev.addProperty("startTime", OffsetDateTime.now().plusDays(1).toString());
            ev.addProperty("endTime", OffsetDateTime.now().plusDays(1).plusHours(1).toString());
            long eid = ws.request("a3", "EVENT_CREATE", ev)
                    .getAsJsonObject("data").getAsJsonObject("event").get("id").getAsLong();

            JsonObject exBody = new JsonObject();
            exBody.addProperty("eventId", eid);
            exBody.addProperty("notes", "Hoàn thiện tài liệu API và review bảo mật.");
            exBody.addProperty("timezone", "Asia/Ho_Chi_Minh");
            HttpResponse<String> exResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/ai/extract-action-items"))
                            .header("Cookie", u.cookie())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(exBody.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, exResp.statusCode());
            JsonArray extracted = JsonParser.parseString(exResp.body()).getAsJsonObject()
                    .getAsJsonObject("data").getAsJsonArray("items");
            assertEquals(2, extracted.size());
            assertEquals(u.id(), extracted.get(0).getAsJsonObject().get("suggestedAssigneeId").getAsLong());
            JsonObject second = extracted.get(1).getAsJsonObject();
            assertTrue(!second.has("suggestedAssigneeId") || second.get("suggestedAssigneeId").isJsonNull());
        } finally {
            ws.closeBlocking();
        }
    }
}
