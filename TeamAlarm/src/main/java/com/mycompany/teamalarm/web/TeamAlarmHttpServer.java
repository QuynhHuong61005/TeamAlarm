package com.mycompany.teamalarm.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.service.AiEventService;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import com.mycompany.teamalarm.util.JsonUtil;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.protocol.WsResponse;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import io.javalin.http.staticfiles.Location;
import io.javalin.json.JsonMapper;
import io.javalin.websocket.WsConfig;
import io.javalin.websocket.WsContext;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Máy chủ hợp nhất Javalin 6 (Jetty nhúng) phục vụ trên 1 cổng duy nhất:
 * - Static React SPA + SPA fallback (từ WEB_DIST_DIR hoặc classpath /web/)
 * - REST API: /api/health, /api/config, /api/auth/* (HttpOnly Cookie ta_session)
 * - WebSocket: /ws (kiểm tra Origin, đọc cookie xác thực, Virtual Threads).
 */
public final class TeamAlarmHttpServer {

    public static final String SESSION_COOKIE_NAME = "ta_session";
    private static final int CLOSE_CODE_INVALID_ORIGIN = 4003;
    private static final String APP_VERSION = "2.0.0";

    private static final Logger LOG = LoggerFactory.getLogger(TeamAlarmHttpServer.class);

    private final DatabaseConfig config;
    private final DatabaseManager db;
    private final AuthService authService;
    private final WsMessageDispatcher dispatcher;
    private final SessionRegistry sessionRegistry;
    private final AuthRateLimiter rateLimiter;
    private final OriginValidator originValidator;
    private final AiEventService aiEventService;
    private final ExecutorService wsWorkerExecutor;
    private final ConcurrentHashMap<String, JavalinWsConnection> wsConnections = new ConcurrentHashMap<>();

    private Javalin app;
    private byte[] cachedIndexHtml;

    public TeamAlarmHttpServer(
            DatabaseConfig config,
            DatabaseManager db,
            AuthService authService,
            WsMessageDispatcher dispatcher,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter,
            OriginValidator originValidator) {
        this(config, db, authService, dispatcher, sessionRegistry, rateLimiter, originValidator, null);
    }

    public TeamAlarmHttpServer(
            DatabaseConfig config,
            DatabaseManager db,
            AuthService authService,
            WsMessageDispatcher dispatcher,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter,
            OriginValidator originValidator,
            AiEventService aiEventService) {
        this.config = config;
        this.db = db;
        this.authService = authService;
        this.dispatcher = dispatcher;
        this.sessionRegistry = sessionRegistry;
        this.rateLimiter = (rateLimiter != null) ? rateLimiter : new AuthRateLimiter();
        this.originValidator = (originValidator != null)
                ? originValidator
                : new OriginValidator(config.getAllowedOrigins(), config.isProduction());
        this.aiEventService = aiEventService;
        this.wsWorkerExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    public void start(String host, int port) {
        StaticSource staticSource = detectStaticSource();
        this.cachedIndexHtml = loadIndexHtml(staticSource);

        JsonMapper gsonMapper = new JsonMapper() {
            @Override
            public @NotNull String toJsonString(@NotNull Object obj, @NotNull Type type) {
                return JsonUtil.gson().toJson(obj, type);
            }

            @Override
            public <T> @NotNull T fromJsonString(@NotNull String json, @NotNull Type targetType) {
                return JsonUtil.gson().fromJson(json, targetType);
            }
        };

        this.app = Javalin.create(cfg -> {
            cfg.jsonMapper(gsonMapper);
            cfg.showJavalinBanner = false;
            cfg.http.maxRequestSize = 1_048_576L; // 1 MB
            cfg.jetty.modifyWebSocketServletFactory(factory -> {
                factory.setMaxTextMessageSize(config.getWsMaxMessageBytes());
                factory.setIdleTimeout(Duration.ofSeconds(Math.max(60, config.getWsHeartbeatSeconds() * 3L)));
            });

            if (staticSource.type() == StaticSourceType.EXTERNAL) {
                cfg.staticFiles.add(sf -> {
                    sf.hostedPath = "/";
                    sf.directory = staticSource.path();
                    sf.location = Location.EXTERNAL;
                });
                LOG.info("Phục vụ static frontend từ thư mục ngoài: {}", staticSource.path());
            } else if (staticSource.type() == StaticSourceType.CLASSPATH) {
                cfg.staticFiles.add(sf -> {
                    sf.hostedPath = "/";
                    sf.directory = "web";
                    sf.location = Location.CLASSPATH;
                });
                LOG.info("Phục vụ static frontend từ classpath: /web/");
            } else {
                LOG.info("Chưa có bundle frontend tĩnh (chế độ chỉ chạy API/WS).");
            }
        });

        // Header bảo mật HTTP & Cache-Control cho assets có hash / index.html
        app.before(ctx -> {
            ctx.header("X-Content-Type-Options", "nosniff");
            ctx.header("X-Frame-Options", "DENY");
            ctx.header("Referrer-Policy", "strict-origin-when-cross-origin");
            ctx.header("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            ctx.header("Content-Security-Policy",
                    "default-src 'self'; "
                            + "script-src 'self'; "
                            + "style-src 'self' 'unsafe-inline'; "
                            + "img-src 'self' data: https:; "
                            + "font-src 'self' data:; "
                            + "connect-src 'self' ws: wss:; "
                            + "object-src 'none'; "
                            + "base-uri 'self'; "
                            + "frame-ancestors 'none'");
            if (config.isProduction() || isForwardedHttps(ctx)) {
                ctx.header("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
            }
            if (ctx.path().startsWith("/assets/")) {
                ctx.header("Cache-Control", "public, max-age=31536000, immutable");
            } else if (ctx.path().equals("/") || ctx.path().endsWith(".html")) {
                ctx.header("Cache-Control", "no-cache");
            }
        });

        // Chuẩn hóa lỗi ServiceException & lỗi JSON trên REST API
        app.exception(ServiceException.class, (ex, ctx) -> {
            ctx.status(mapErrorStatus(ex.getCode()));
            ctx.json(errorBody(ex.getCode(), ex.getMessage(), ex.getDetails()));
        });
        app.exception(JsonSyntaxException.class, (ex, ctx) -> {
            ctx.status(HttpStatus.BAD_REQUEST);
            ctx.json(errorBody(ErrorCode.VALIDATION_ERROR, "Nội dung JSON không hợp lệ", null));
        });
        app.exception(Exception.class, (ex, ctx) -> {
            LOG.error("Lỗi HTTP không mong muốn tại {} {}", ctx.method(), ctx.path(), ex);
            ctx.status(HttpStatus.INTERNAL_SERVER_ERROR);
            ctx.json(errorBody(ErrorCode.INTERNAL_ERROR, "Lỗi nội bộ máy chủ", null));
        });

        // Đăng ký REST API
        app.get("/api/health", this::handleHealth);
        app.get("/api/config", this::handleConfig);
        app.post("/api/auth/register", this::handleRegister);
        app.post("/api/auth/login", this::handleLogin);
        app.get("/api/auth/me", this::handleMe);
        app.post("/api/auth/change-password", this::handleChangePassword);
        app.post("/api/auth/logout", this::handleLogout);
        app.post("/api/ai/parse-event", this::handleAiParseEvent);

        // Đăng ký WebSocket /ws
        app.ws("/ws", this::configureWebSocket);

        // SPA fallback cho mọi route frontend không phải /api/* hoặc /ws
        app.error(404, ctx -> {
            String path = ctx.path();
            if (path.startsWith("/api/") || path.equals("/api") || path.startsWith("/ws")) {
                ctx.json(errorBody(ErrorCode.NOT_FOUND, "Không tìm thấy đường dẫn: " + path, null));
                return;
            }
            if (cachedIndexHtml != null && "GET".equalsIgnoreCase(ctx.method().name()) && !looksLikeStaticAsset(path)) {
                ctx.status(HttpStatus.OK);
                ctx.contentType("text/html; charset=utf-8");
                ctx.header("Cache-Control", "no-cache");
                ctx.result(cachedIndexHtml);
            }
        });

        app.start(host, port);
        LOG.info("TeamAlarmHttpServer đã sẵn sàng tại http://{}:{}", host, app.port());
    }

    public int getPort() {
        return (app != null) ? app.port() : -1;
    }

    public void stop() {
        try {
            if (app != null) {
                app.stop();
            }
        } finally {
            wsWorkerExecutor.shutdown();
            try {
                wsWorkerExecutor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            wsConnections.clear();
        }
    }

    private void handleHealth(Context ctx) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("appEnv", config.getAppEnv());
        body.put("activeWsConnections", sessionRegistry.getActiveConnectionCount());
        body.put("serverTime", OffsetDateTime.now().toString());
        try {
            DatabaseManager.HealthCheckResult health = db.checkHealth();
            body.put("status", health.isSchemaReady() ? "UP" : "DEGRADED");
            body.put("database", "OK");
            body.put("schemaReady", health.isSchemaReady());
            ctx.status(HttpStatus.OK).json(body);
        } catch (Exception e) {
            LOG.warn("Health check DB thất bại: {}", e.getMessage());
            body.put("status", "DOWN");
            body.put("database", "ERROR");
            ctx.status(HttpStatus.SERVICE_UNAVAILABLE).json(body);
        }
    }

    private void handleConfig(Context ctx) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("appEnv", config.getAppEnv());
        data.put("mailEnabled", config.isMailEnabled());
        data.put("aiEnabled", config.isAiEnabled() && aiEventService != null && aiEventService.isAiEnabled());
        data.put("version", APP_VERSION);
        ctx.json(data);
    }

    private void handleRegister(Context ctx) {
        rateLimiter.checkRegister(resolveClientIp(ctx));
        JsonObject p = parseJsonObject(ctx.body());
        AuthService.AuthResult result = authService.register(
                getString(p, "username"),
                getString(p, "email"),
                getString(p, "password"),
                getString(p, "fullName")
        );
        setSessionCookie(ctx, result.token(), config.getAuthTokenTtlHours() * 3600L);
        ctx.status(HttpStatus.CREATED).json(okBody(Map.of(
                "user", result.user(),
                "expiresAtEpochSec", result.expiresAtEpochSec()
        )));
    }

    private void handleLogin(Context ctx) {
        JsonObject p = parseJsonObject(ctx.body());
        String identifier = getString(p, "usernameOrEmail");
        if (identifier == null) {
            identifier = getString(p, "username");
        }
        rateLimiter.checkLogin(resolveClientIp(ctx), identifier);
        AuthService.AuthResult result = authService.login(identifier, getString(p, "password"));
        setSessionCookie(ctx, result.token(), config.getAuthTokenTtlHours() * 3600L);
        ctx.json(okBody(Map.of(
                "user", result.user(),
                "expiresAtEpochSec", result.expiresAtEpochSec()
        )));
    }

    private void handleMe(Context ctx) {
        String token = ctx.cookie(SESSION_COOKIE_NAME);
        if (token == null || token.isBlank()) {
            ctx.status(HttpStatus.UNAUTHORIZED)
                    .json(errorBody(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập", null));
            return;
        }
        try {
            User user = authService.authenticateToken(token);
            ctx.json(okBody(Map.of("user", user)));
        } catch (ServiceException ex) {
            clearSessionCookie(ctx);
            throw ex;
        }
    }

    private void handleChangePassword(Context ctx) {
        String token = ctx.cookie(SESSION_COOKIE_NAME);
        User currentUser = authService.authenticateToken(token);
        JsonObject p = parseJsonObject(ctx.body());
        AuthService.AuthResult result = authService.changePassword(
                currentUser.getId(),
                getString(p, "oldPassword"),
                getString(p, "newPassword")
        );
        setSessionCookie(ctx, result.token(), config.getAuthTokenTtlHours() * 3600L);
        String keepWsId = ctx.header("X-WS-Session-Id");
        sessionRegistry.closeOtherSessionsById(
                currentUser.getId(),
                (keepWsId != null && !keepWsId.isBlank()) ? keepWsId.trim() : null,
                "PASSWORD_CHANGED",
                "Mật khẩu đã được thay đổi trên thiết bị khác"
        );
        ctx.json(okBody(Map.of(
                "user", result.user(),
                "expiresAtEpochSec", result.expiresAtEpochSec()
        )));
    }

    private void handleLogout(Context ctx) {
        clearSessionCookie(ctx);
        ctx.json(okBody(Map.of("loggedOut", true)));
    }

    private void handleAiParseEvent(Context ctx) {
        String token = ctx.cookie(SESSION_COOKIE_NAME);
        if (token == null || token.isBlank()) {
            ctx.status(HttpStatus.UNAUTHORIZED)
                    .json(errorBody(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập", null));
            return;
        }
        User currentUser;
        try {
            currentUser = authService.authenticateToken(token);
        } catch (ServiceException ex) {
            clearSessionCookie(ctx);
            throw ex;
        }
        if (aiEventService == null || !aiEventService.isAiEnabled()) {
            throw new ServiceException(
                    ErrorCode.AI_UNAVAILABLE,
                    "Tính năng AI hiện chưa được bật trên máy chủ.");
        }

        JsonObject p = parseJsonObject(ctx.body());
        String prompt = getString(p, "prompt");
        String modeRaw = getString(p, "mode");
        AiEventService.Mode mode;
        if (modeRaw == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chế độ mode phải là CREATE hoặc EDIT.");
        }
        try {
            mode = AiEventService.Mode.valueOf(modeRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chế độ mode phải là CREATE hoặc EDIT.");
        }

        String timezone = getString(p, "timezone");
        Long eventId = getOptionalLong(p, "eventId");
        AiEventService.DraftInput currentDraft = parseDraftInput(p);

        AiEventService.ParseEventResult result = aiEventService.parseEvent(
                currentUser.getId(),
                new AiEventService.ParseEventRequest(prompt, mode, timezone, eventId, currentDraft));
        ctx.json(okBody(result));
    }

    private static AiEventService.DraftInput parseDraftInput(JsonObject root) {
        if (root == null || !root.has("currentDraft") || root.get("currentDraft").isJsonNull()) {
            return null;
        }
        if (!root.get("currentDraft").isJsonObject()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường currentDraft không hợp lệ.");
        }
        JsonObject d = root.getAsJsonObject("currentDraft");
        List<EventReminderDao.ReminderSlot> reminders = null;
        if (d.has("reminders") && !d.get("reminders").isJsonNull()) {
            if (!d.get("reminders").isJsonArray()) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường currentDraft.reminders không hợp lệ.");
            }
            reminders = new ArrayList<>();
            JsonArray arr = d.getAsJsonArray("reminders");
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                JsonObject rObj = el.getAsJsonObject();
                Long mins = getOptionalLong(rObj, "remindBeforeMinutes");
                if (mins == null || mins < 0) {
                    continue;
                }
                String chRaw = getString(rObj, "channel");
                ReminderChannel ch = ReminderChannel.WEBSOCKET;
                if (chRaw != null) {
                    ch = switch (chRaw.trim().toUpperCase(Locale.ROOT)) {
                        case "EMAIL" -> ReminderChannel.EMAIL;
                        case "BOTH" -> ReminderChannel.BOTH;
                        default -> ReminderChannel.WEBSOCKET;
                    };
                }
                reminders.add(new EventReminderDao.ReminderSlot(mins.intValue(), ch));
            }
        }
        return new AiEventService.DraftInput(
                getOptionalLong(d, "groupId"),
                getString(d, "title"),
                getRawString(d, "description"),
                getRawString(d, "location"),
                getString(d, "color"),
                getString(d, "startTime"),
                getString(d, "endTime"),
                reminders
        );
    }

    private void configureWebSocket(WsConfig ws) {
        ws.onConnect(ctx -> {
            String origin = ctx.header("Origin");
            String host = ctx.header("Host");
            if (!originValidator.isAllowed(origin, host)) {
                LOG.warn("Từ chối kết nối WebSocket sai Origin: origin='{}', host='{}'", origin, host);
                ctx.closeSession(CLOSE_CODE_INVALID_ORIGIN, "INVALID_ORIGIN");
                return;
            }

            String clientIp = resolveWsClientIp(ctx);
            JavalinWsConnection conn = new JavalinWsConnection(ctx, clientIp);
            wsConnections.put(ctx.sessionId(), conn);

            // Tự động gắn userId nếu có cookie ta_session hợp lệ
            String cookieToken = ctx.cookie(SESSION_COOKIE_NAME);
            if (cookieToken != null && !cookieToken.isBlank()) {
                try {
                    User user = authService.authenticateToken(cookieToken);
                    conn.setAuthenticatedUserId(user.getId());
                } catch (ServiceException ex) {
                    LOG.debug("Cookie WebSocket không hợp lệ hoặc đã hết hạn: {}", ex.getMessage());
                }
            }
        });

        ws.onMessage(ctx -> {
            JavalinWsConnection conn = wsConnections.get(ctx.sessionId());
            if (conn == null) {
                return;
            }
            String message = ctx.message();
            if (message == null) {
                return;
            }
            int byteLen = message.getBytes(StandardCharsets.UTF_8).length;
            if (byteLen > config.getWsMaxMessageBytes()) {
                WsResponse tooLarge = WsResponse.error(
                        null, null, ErrorCode.VALIDATION_ERROR,
                        "Kích thước gói tin vượt quá giới hạn " + config.getWsMaxMessageBytes() + " bytes", null);
                sessionRegistry.sendRaw(conn, JsonUtil.toJson(tooLarge));
                return;
            }

            wsWorkerExecutor.submit(() -> {
                WsResponse response = dispatcher.handleMessage(conn, message);
                sessionRegistry.sendRaw(conn, JsonUtil.toJson(response));
            });
        });

        ws.onClose(ctx -> {
            JavalinWsConnection conn = wsConnections.remove(ctx.sessionId());
            if (conn != null) {
                SessionRegistry.UnbindResult unbind = sessionRegistry.unbind(conn);
                if (unbind.becameOffline()) {
                    wsWorkerExecutor.submit(() -> dispatcher.broadcastPresenceChange(unbind.userId(), false));
                }
            }
        });

        ws.onError(ctx -> {
            Throwable err = ctx.error();
            if (err != null) {
                LOG.warn("Lỗi WebSocket trên session {}: {}", ctx.sessionId(), err.getMessage());
            }
        });
    }

    private void setSessionCookie(Context ctx, String token, long maxAgeSeconds) {
        boolean secure = config.isProduction() || isForwardedHttps(ctx);
        StringBuilder cookie = new StringBuilder();
        cookie.append(SESSION_COOKIE_NAME).append('=').append(token)
                .append("; Path=/")
                .append("; Max-Age=").append(maxAgeSeconds)
                .append("; HttpOnly")
                .append("; SameSite=Lax");
        if (secure) {
            cookie.append("; Secure");
        }
        ctx.header("Set-Cookie", cookie.toString());
    }

    private void clearSessionCookie(Context ctx) {
        boolean secure = config.isProduction() || isForwardedHttps(ctx);
        StringBuilder cookie = new StringBuilder();
        cookie.append(SESSION_COOKIE_NAME).append("=")
                .append("; Path=/")
                .append("; Max-Age=0")
                .append("; HttpOnly")
                .append("; SameSite=Lax");
        if (secure) {
            cookie.append("; Secure");
        }
        ctx.header("Set-Cookie", cookie.toString());
    }

    private boolean isForwardedHttps(Context ctx) {
        if ("https".equalsIgnoreCase(ctx.scheme())) {
            return true;
        }
        if (config.isTrustProxy()) {
            String proto = ctx.header("X-Forwarded-Proto");
            if (proto != null) {
                return proto.split(",")[0].trim().equalsIgnoreCase("https");
            }
        }
        return false;
    }

    private String resolveClientIp(Context ctx) {
        if (config.isTrustProxy()) {
            String xff = ctx.header("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                return xff.split(",")[0].trim();
            }
        }
        return ctx.ip();
    }

    private String resolveWsClientIp(WsContext ctx) {
        if (config.isTrustProxy()) {
            String xff = ctx.header("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                return xff.split(",")[0].trim();
            }
        }
        try {
            return ctx.session.getRemoteAddress() != null
                    ? ctx.session.getRemoteAddress().toString()
                    : "unknown";
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    private enum StaticSourceType { EXTERNAL, CLASSPATH, NONE }

    private record StaticSource(StaticSourceType type, String path) {
    }

    private StaticSource detectStaticSource() {
        String configuredDir = config.getWebDistDir();
        if (configuredDir != null && !configuredDir.isBlank()) {
            Path p = Path.of(configuredDir);
            if (Files.isDirectory(p) && Files.isRegularFile(p.resolve("index.html"))) {
                return new StaticSource(StaticSourceType.EXTERNAL, p.toAbsolutePath().toString());
            }
        }
        if (getClass().getClassLoader().getResource("web/index.html") != null) {
            return new StaticSource(StaticSourceType.CLASSPATH, "web");
        }
        return new StaticSource(StaticSourceType.NONE, "");
    }

    private byte[] loadIndexHtml(StaticSource source) {
        try {
            if (source.type() == StaticSourceType.EXTERNAL) {
                return Files.readAllBytes(Path.of(source.path()).resolve("index.html"));
            }
            if (source.type() == StaticSourceType.CLASSPATH) {
                try (InputStream in = getClass().getClassLoader().getResourceAsStream("web/index.html")) {
                    return (in != null) ? in.readAllBytes() : null;
                }
            }
        } catch (IOException e) {
            LOG.warn("Không thể đọc index.html: {}", e.getMessage());
        }
        return null;
    }

    private static boolean looksLikeStaticAsset(String path) {
        int lastSlash = path.lastIndexOf('/');
        String name = (lastSlash >= 0) ? path.substring(lastSlash + 1) : path;
        return name.contains(".");
    }

    private static Map<String, Object> okBody(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("data", data);
        body.put("serverTime", OffsetDateTime.now().toString());
        return body;
    }

    private static Map<String, Object> errorBody(ErrorCode code, String message, Object details) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code.name());
        err.put("message", message);
        if (details != null) {
            err.put("details", details);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", err);
        body.put("serverTime", OffsetDateTime.now().toString());
        return body;
    }

    private static HttpStatus mapErrorStatus(ErrorCode code) {
        return switch (code) {
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case ACCOUNT_LOCKED, FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
            case DUPLICATE_CONFLICT, VERSION_CONFLICT -> HttpStatus.CONFLICT;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case AI_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private static JsonObject parseJsonObject(String raw) {
        if (raw == null || raw.isBlank()) {
            return new JsonObject();
        }
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    private static String getString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        String val = obj.get(key).getAsString();
        return (val == null || val.isBlank()) ? null : val;
    }

    private static String getRawString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    private static Long getOptionalLong(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsLong();
        } catch (RuntimeException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường " + key + " phải là số nguyên.");
        }
    }
}
