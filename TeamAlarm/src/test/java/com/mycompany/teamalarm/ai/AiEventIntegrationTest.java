package com.mycompany.teamalarm.ai;

import com.google.gson.JsonArray;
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
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.security.AiRateLimiter;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.service.AiEventService;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.web.TeamAlarmHttpServer;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiEventIntegrationTest {

    private static DatabaseManager db;
    private static TeamAlarmHttpServer server;
    private static TeamAlarmHttpServer disabledServer;
    private static String baseUrl;
    private static String disabledBaseUrl;
    private static HttpClient httpClient;

    private static AuthService authService;
    private static GroupDao groupDao;
    private static EventService eventService;
    private static EventParticipantDao participantDao;
    private static final AtomicReference<GeminiClient> stubClient = new AtomicReference<>();

    @BeforeAll
    static void setup() throws Exception {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, false);

        DatabaseConfig enabledCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "development",
                "GEMINI_API_KEY", "test-ai-key",
                "MAIL_ENABLED", "false",
                "AI_RATE_LIMIT_PER_MINUTE", "20"
        ));
        DatabaseConfig disabledCfg = DatabaseConfig.fromSources(new Properties(), Map.of(
                "APP_ENV", "development"
        ));

        UserDao userDao = new UserDao(db);
        GroupRoleDao roleDao = new GroupRoleDao(db);
        groupDao = new GroupDao(db);
        GroupInvitationDao invitationDao = new GroupInvitationDao(db);
        EventDao eventDao = new EventDao(db);
        participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);

        PermissionGuard guard = new PermissionGuard(groupDao);
        TokenManager tm = new TokenManager(enabledCfg.getAuthTokenSecret(), 24);
        SessionRegistry registry = new SessionRegistry();
        NotificationService notificationService = new NotificationService(notificationDao);
        WsRealtimePublisher publisher = new WsRealtimePublisher(registry, notificationService);

        authService = new AuthService(db, userDao, tm, guard);
        GroupService groupService = new GroupService(
                db, userDao, roleDao, groupDao, invitationDao, participantDao,
                notificationDao, guard, publisher);
        eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao,
                notificationDao, guard, publisher);

        AuthRateLimiter authRateLimiter = new AuthRateLimiter();
        OriginValidator originValidator = new OriginValidator(List.of(), false);
        WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                authService, groupService, eventService, notificationService, registry, authRateLimiter);

        GeminiClient delegatingClient = (sys, user, schema) -> {
            GeminiClient delegate = stubClient.get();
            if (delegate == null) {
                throw new GeminiClientException(GeminiClientException.Kind.UPSTREAM_ERROR, "Mock AI error");
            }
            return delegate.generateStructuredJson(sys, user, schema);
        };

        AiEventService enabledAiService = new AiEventService(
                db, eventDao, reminderDao, groupDao, guard,
                new AiRateLimiter(enabledCfg.getAiRateLimitPerMinute()),
                delegatingClient, true, false);

        server = new TeamAlarmHttpServer(
                enabledCfg, db, authService, dispatcher, registry, authRateLimiter, originValidator, enabledAiService);
        server.start("127.0.0.1", 0);
        baseUrl = "http://127.0.0.1:" + server.getPort();

        disabledServer = new TeamAlarmHttpServer(
                disabledCfg, db, authService, dispatcher, registry, authRateLimiter, originValidator);
        disabledServer.start("127.0.0.1", 0);
        disabledBaseUrl = "http://127.0.0.1:" + disabledServer.getPort();

        httpClient = HttpClient.newHttpClient();
    }

    @AfterAll
    static void tearDown() {
        if (server != null) server.stop();
        if (disabledServer != null) disabledServer.stop();
    }

    @AfterEach
    void cleanup() throws SQLException {
        stubClient.set(null);
        try (Connection conn = db.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM events WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ai_test_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM groups WHERE created_by IN (SELECT id FROM users WHERE username LIKE 'ai_test_%')")) {
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM users WHERE username LIKE 'ai_test_%'")) {
                ps.executeUpdate();
            }
        }
    }

    private AuthService.AuthResult registerUser(String suffix) {
        String u = "ai_test_" + suffix;
        return authService.register(u, u + "@local.test", "Pass1234!", "AI Test " + suffix);
    }

    private HttpResponse<String> postAi(String url, String cookieToken, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url + "/api/ai/parse-event"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (cookieToken != null) {
            b.header("Cookie", TeamAlarmHttpServer.SESSION_COOKIE_NAME + "=" + cookieToken);
        }
        return httpClient.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void configReflectsAiEnabledAndDisabledServerReturns503() throws Exception {
        HttpResponse<String> cfgOn = httpClient.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/config")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, cfgOn.statusCode());
        assertTrue(JsonParser.parseString(cfgOn.body()).getAsJsonObject().get("aiEnabled").getAsBoolean());

        HttpResponse<String> cfgOff = httpClient.send(
                HttpRequest.newBuilder(URI.create(disabledBaseUrl + "/api/config")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, cfgOff.statusCode());
        assertFalse(JsonParser.parseString(cfgOff.body()).getAsJsonObject().get("aiEnabled").getAsBoolean());

        AuthService.AuthResult user = registerUser("off");
        HttpResponse<String> res = postAi(disabledBaseUrl, user.token(),
                "{\"prompt\":\"Họp mai 9h\",\"mode\":\"CREATE\"}");
        assertEquals(503, res.statusCode());
        assertEquals("AI_UNAVAILABLE", JsonParser.parseString(res.body()).getAsJsonObject()
                .getAsJsonObject("error").get("code").getAsString());
    }

    @Test
    void validatesAuthPayloadAndHandlesUpstreamFailure() throws Exception {
        HttpResponse<String> unauth = postAi(baseUrl, null, "{\"prompt\":\"Họp\",\"mode\":\"CREATE\"}");
        assertEquals(401, unauth.statusCode());

        AuthService.AuthResult user = registerUser("val");
        assertEquals(400, postAi(baseUrl, user.token(), "{\"prompt\":\"   \",\"mode\":\"CREATE\"}").statusCode());
        assertEquals(400, postAi(baseUrl, user.token(),
                "{\"prompt\":\"" + "a".repeat(501) + "\",\"mode\":\"CREATE\"}").statusCode());
        assertEquals(400, postAi(baseUrl, user.token(),
                "{\"prompt\":\"Họp\",\"mode\":\"CREATE\",\"timezone\":\"Invalid/Zone\"}").statusCode());

        stubClient.set((s, u, sc) -> {
            throw new GeminiClientException(GeminiClientException.Kind.UPSTREAM_ERROR, "Gemini lỗi tạm thời");
        });
        HttpResponse<String> err503 = postAi(baseUrl, user.token(),
                "{\"prompt\":\"Họp mai 9h\",\"mode\":\"CREATE\"}");
        assertEquals(503, err503.statusCode());
    }

    @Test
    void createAppliesGroupRoleGuardDefaultDurationEmailDowngradeAndRefineDraft() throws Exception {
        AuthService.AuthResult owner = registerUser("owner");
        AuthService.AuthResult viewer = registerUser("viewer");

        Group g = new Group();
        g.setName("Đồ án Mạng");
        g.setCreatedBy(owner.user().getId());
        Group createdGroup = groupDao.createGroupWithOwner(g);
        try (Connection conn = db.getConnection()) {
            groupDao.addMember(conn, createdGroup.getId(), viewer.user().getId(), GroupRoleCode.VIEWER);
        }

        // 1. OWNER tạo trong nhóm, thiếu endTime, nhắc EMAIL khi mailEnabled=false
        stubClient.set((sys, usr, schema) -> {
            JsonObject out = new JsonObject();
            out.addProperty("title", "Họp nhóm Mạng");
            out.addProperty("location", "B204");
            out.addProperty("groupId", createdGroup.getId());
            out.addProperty("startTime", "2026-12-30T19:00:00+07:00");
            JsonArray rems = new JsonArray();
            JsonObject r = new JsonObject();
            r.addProperty("remindBeforeMinutes", 30);
            r.addProperty("channel", "EMAIL");
            rems.add(r);
            out.add("reminders", rems);
            return out;
        });

        HttpResponse<String> resOwner = postAi(baseUrl, owner.token(),
                "{\"prompt\":\"Họp nhóm Mạng 30/12 lúc 19h ở B204 nhắc email 30p\",\"mode\":\"CREATE\",\"timezone\":\"Asia/Ho_Chi_Minh\"}");
        assertEquals(200, resOwner.statusCode());
        JsonObject data = JsonParser.parseString(resOwner.body()).getAsJsonObject().getAsJsonObject("data");
        JsonObject draft = data.getAsJsonObject("draft");
        assertEquals(createdGroup.getId().longValue(), draft.get("groupId").getAsLong());
        assertEquals("Đồ án Mạng", draft.get("groupName").getAsString());
        assertTrue(OffsetDateTime.parse(draft.get("endTime").getAsString())
                .isEqual(OffsetDateTime.parse("2026-12-30T20:00:00+07:00")));
        assertEquals("WEBSOCKET", draft.getAsJsonArray("reminders").get(0).getAsJsonObject().get("channel").getAsString());
        assertTrue(data.getAsJsonArray("warnings").size() >= 2);

        // 2. Tinh chỉnh currentDraft ở CREATE: đổi mỗi location và chuyển về cá nhân (groupId=-1)
        stubClient.set((sys, usr, schema) -> {
            JsonObject out = new JsonObject();
            out.addProperty("location", "C102");
            out.addProperty("groupId", -1);
            return out;
        });
        JsonObject refineReq = new JsonObject();
        refineReq.addProperty("prompt", "Chuyển về lịch cá nhân ở C102");
        refineReq.addProperty("mode", "CREATE");
        refineReq.addProperty("timezone", "Asia/Ho_Chi_Minh");
        refineReq.add("currentDraft", draft);

        HttpResponse<String> resRefine = postAi(baseUrl, owner.token(), refineReq.toString());
        assertEquals(200, resRefine.statusCode());
        JsonObject refined = JsonParser.parseString(resRefine.body()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonObject("draft");
        assertTrue(!refined.has("groupId") || refined.get("groupId").isJsonNull());
        assertEquals("Họp nhóm Mạng", refined.get("title").getAsString());
        assertEquals("C102", refined.get("location").getAsString());
        assertTrue(OffsetDateTime.parse(refined.get("startTime").getAsString())
                .isEqual(OffsetDateTime.parse("2026-12-30T19:00:00+07:00")));

        // 3. VIEWER nhắc tới nhóm -> tự ép về Lịch cá nhân + warning
        stubClient.set((sys, usr, schema) -> {
            JsonObject out = new JsonObject();
            out.addProperty("title", "Họp thử");
            out.addProperty("groupId", createdGroup.getId());
            out.addProperty("startTime", "2026-12-30T10:00:00+07:00");
            out.addProperty("endTime", "2026-12-30T11:00:00+07:00");
            return out;
        });
        HttpResponse<String> resViewer = postAi(baseUrl, viewer.token(),
                "{\"prompt\":\"Tạo lịch nhóm Đồ án Mạng\",\"mode\":\"CREATE\"}");
        assertEquals(200, resViewer.statusCode());
        JsonObject vData = JsonParser.parseString(resViewer.body()).getAsJsonObject().getAsJsonObject("data");
        assertTrue(!vData.getAsJsonObject("draft").has("groupId")
                || vData.getAsJsonObject("draft").get("groupId").isJsonNull());
        assertTrue(vData.getAsJsonArray("warnings").toString().contains("VIEWER"));
    }

    @Test
    void editLocksGroupShiftsDurationClearsLocationAndChecksPermissions() throws Exception {
        AuthService.AuthResult owner = registerUser("edit_owner");
        AuthService.AuthResult viewer = registerUser("edit_viewer");

        Group g = new Group();
        g.setName("Nhóm LTM");
        g.setCreatedBy(owner.user().getId());
        Group grp = groupDao.createGroupWithOwner(g);
        try (Connection conn = db.getConnection()) {
            groupDao.addMember(conn, grp.getId(), viewer.user().getId(), GroupRoleCode.VIEWER);
        }

        Event ev = eventService.createEvent(owner.user().getId(), new EventService.CreateEventRequest(
                grp.getId(),
                "Báo cáo Sprint",
                "Chuẩn bị slide",
                "Phòng A1",
                "#10B981",
                OffsetDateTime.parse("2026-12-28T14:00:00+07:00"),
                OffsetDateTime.parse("2026-12-28T16:00:00+07:00"),
                List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET))
        ));

        // VIEWER bị chặn 403
        assertEquals(403, postAi(baseUrl, viewer.token(),
                "{\"prompt\":\"Dời sang 18h\",\"mode\":\"EDIT\",\"eventId\":" + ev.getId() + "}").statusCode());

        // OWNER dời startTime + xóa location + AI cố đổi nhóm sang -1 -> vẫn giữ grpId, giữ duration 2h, xóa location
        stubClient.set((sys, usr, schema) -> {
            JsonObject out = new JsonObject();
            out.addProperty("startTime", "2026-12-29T20:00:00+07:00");
            out.addProperty("clearLocation", true);
            out.addProperty("groupId", -1);
            return out;
        });

        HttpResponse<String> res = postAi(baseUrl, owner.token(),
                "{\"prompt\":\"Dời sang 29/12 20h, bỏ địa điểm, chuyển cá nhân\",\"mode\":\"EDIT\",\"timezone\":\"Asia/Ho_Chi_Minh\",\"eventId\":" + ev.getId() + "}");
        assertEquals(200, res.statusCode());
        JsonObject data = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("data");
        JsonObject draft = data.getAsJsonObject("draft");

        assertEquals(grp.getId().longValue(), draft.get("groupId").getAsLong());
        assertEquals("Báo cáo Sprint", draft.get("title").getAsString());
        assertEquals("Chuẩn bị slide", draft.get("description").getAsString());
        assertTrue(!draft.has("location") || draft.get("location").isJsonNull());
        assertTrue(OffsetDateTime.parse(draft.get("endTime").getAsString())
                .isEqual(OffsetDateTime.parse("2026-12-29T22:00:00+07:00")));
        assertTrue(data.getAsJsonArray("warnings").size() >= 1);

        // Hủy sự kiện -> 400
        eventService.cancelEvent(owner.user().getId(), ev.getId(), ev.getVersion());
        assertEquals(400, postAi(baseUrl, owner.token(),
                "{\"prompt\":\"Dời sang 21h\",\"mode\":\"EDIT\",\"eventId\":" + ev.getId() + "}").statusCode());
    }

    @Test
    void conflictDetectionHandlesZeroMinuteAdjacentDeclinedCancelledAndSelf() throws Exception {
        AuthService.AuthResult u = registerUser("conflict");
        Long uid = u.user().getId();

        // Lịch liền kề trước: 18:00-19:00 (KHÔNG trùng)
        eventService.createEvent(uid, new EventService.CreateEventRequest(
                null, "Adjacent Before", null, null, "#2563EB",
                OffsetDateTime.parse("2026-12-31T18:00:00+07:00"),
                OffsetDateTime.parse("2026-12-31T19:00:00+07:00"),
                List.of()));

        // Lịch 0 phút đúng biên startTime 19:00 (TRÙNG)
        eventService.createEvent(uid, new EventService.CreateEventRequest(
                null, "Zero Min Boundary", null, null, "#2563EB",
                OffsetDateTime.parse("2026-12-31T19:00:00+07:00"),
                OffsetDateTime.parse("2026-12-31T19:00:00+07:00"),
                List.of()));

        // Lịch trùng thường 19:30-20:30 (TRÙNG)
        Event selfEv = eventService.createEvent(uid, new EventService.CreateEventRequest(
                null, "Self Overlap", null, null, "#2563EB",
                OffsetDateTime.parse("2026-12-31T19:30:00+07:00"),
                OffsetDateTime.parse("2026-12-31T20:30:00+07:00"),
                List.of()));

        // Lịch đã từ chối DECLINED (KHÔNG trùng)
        Event declinedEv = eventService.createEvent(uid, new EventService.CreateEventRequest(
                null, "Declined Event", null, null, "#2563EB",
                OffsetDateTime.parse("2026-12-31T19:15:00+07:00"),
                OffsetDateTime.parse("2026-12-31T19:45:00+07:00"),
                List.of()));
        try (Connection conn = db.getConnection()) {
            participantDao.upsertParticipant(conn, declinedEv.getId(), uid, RsvpStatus.DECLINED);
        }

        // Lịch đã hủy CANCELLED (KHÔNG trùng)
        Event cancelledEv = eventService.createEvent(uid, new EventService.CreateEventRequest(
                null, "Cancelled Event", null, null, "#2563EB",
                OffsetDateTime.parse("2026-12-31T19:10:00+07:00"),
                OffsetDateTime.parse("2026-12-31T19:50:00+07:00"),
                List.of()));
        eventService.cancelEvent(uid, cancelledEv.getId(), cancelledEv.getVersion());

        stubClient.set((sys, usr, schema) -> {
            JsonObject out = new JsonObject();
            out.addProperty("title", "New Check");
            out.addProperty("startTime", "2026-12-31T19:00:00+07:00");
            out.addProperty("endTime", "2026-12-31T20:00:00+07:00");
            return out;
        });

        // Trong EDIT chính selfEv -> chỉ báo trùng "Zero Min Boundary"
        HttpResponse<String> res = postAi(baseUrl, u.token(),
                "{\"prompt\":\"Cập nhật\",\"mode\":\"EDIT\",\"timezone\":\"Asia/Ho_Chi_Minh\",\"eventId\":" + selfEv.getId() + "}");
        assertEquals(200, res.statusCode());
        JsonArray conflicts = JsonParser.parseString(res.body()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonArray("conflicts");
        assertEquals(1, conflicts.size());
        assertEquals("Zero Min Boundary", conflicts.get(0).getAsJsonObject().get("title").getAsString());

        // Trong CREATE -> báo trùng cả 2 ("Zero Min Boundary" và "Self Overlap")
        HttpResponse<String> resCreate = postAi(baseUrl, u.token(),
                "{\"prompt\":\"Tạo mới\",\"mode\":\"CREATE\",\"timezone\":\"Asia/Ho_Chi_Minh\"}");
        assertEquals(200, resCreate.statusCode());
        JsonArray createConflicts = JsonParser.parseString(resCreate.body()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonArray("conflicts");
        assertEquals(2, createConflicts.size());
    }
}
