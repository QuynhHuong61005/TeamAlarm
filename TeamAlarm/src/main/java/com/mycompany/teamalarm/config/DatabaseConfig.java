package com.mycompany.teamalarm.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Nạp cấu hình kết nối PostgreSQL, HikariCP, Javalin HTTP/WS, bảo mật & bootstrap admin.
 * Thứ tự ưu tiên: Biến môi trường (bao gồm DATABASE_URL / PORT chuẩn cloud) > db.properties ngoài > resource classpath.
 */
public final class DatabaseConfig {

    public static final String DEFAULT_DEV_SECRET = "TeamAlarm-Dev-Secret-Change-Me-2026";
    private static final String DEFAULT_RESOURCE = "db.properties";
    private static final int MIN_PROD_SECRET_LENGTH = 32;

    private final String appEnv;
    private final String serverHost;
    private final int serverPort;
    private final List<String> allowedOrigins;
    private final boolean trustProxy;
    private final String webDistDir;
    private final boolean seedDemo;

    private final String adminUsername;
    private final String adminEmail;
    private final String adminPassword;
    private final String adminFullName;

    private final String host;
    private final int port;
    private final String databaseName;
    private final String username;
    private final String password;
    private final String sslMode;

    private final int poolMaxSize;
    private final int poolMinIdle;
    private final long connectionTimeoutMs;
    private final long idleTimeoutMs;
    private final long maxLifetimeMs;

    private final boolean autoInit;
    private final boolean resetOnStart;

    private final String authTokenSecret;
    private final long authTokenTtlHours;

    private final String wsHost;
    private final int wsPort;
    private final int wsHeartbeatSeconds;
    private final int wsMaxMessageBytes;

    private final long schedulerScanIntervalSeconds;
    private final int schedulerBatchSize;
    private final long schedulerCompleteIntervalSeconds;

    private final boolean mailEnabled;
    private final String mailSmtpHost;
    private final int mailSmtpPort;
    private final String mailSmtpUser;
    private final String mailSmtpPassword;
    private final String mailFromName;

    private final String geminiApiKey;
    private final String geminiModel;
    private final String geminiApiBaseUrl;
    private final int aiTimeoutSeconds;
    private final int aiRateLimitPerMinute;

    private DatabaseConfig(
            String appEnv,
            String serverHost,
            int serverPort,
            List<String> allowedOrigins,
            boolean trustProxy,
            String webDistDir,
            boolean seedDemo,
            String adminUsername,
            String adminEmail,
            String adminPassword,
            String adminFullName,
            String host,
            int port,
            String databaseName,
            String username,
            String password,
            String sslMode,
            int poolMaxSize,
            int poolMinIdle,
            long connectionTimeoutMs,
            long idleTimeoutMs,
            long maxLifetimeMs,
            boolean autoInit,
            boolean resetOnStart,
            String authTokenSecret,
            long authTokenTtlHours,
            String wsHost,
            int wsPort,
            int wsHeartbeatSeconds,
            int wsMaxMessageBytes,
            long schedulerScanIntervalSeconds,
            int schedulerBatchSize,
            long schedulerCompleteIntervalSeconds,
            boolean mailEnabled,
            String mailSmtpHost,
            int mailSmtpPort,
            String mailSmtpUser,
            String mailSmtpPassword,
            String mailFromName,
            String geminiApiKey,
            String geminiModel,
            String geminiApiBaseUrl,
            int aiTimeoutSeconds,
            int aiRateLimitPerMinute) {
        this.appEnv = appEnv;
        this.serverHost = serverHost;
        this.serverPort = serverPort;
        this.allowedOrigins = allowedOrigins;
        this.trustProxy = trustProxy;
        this.webDistDir = webDistDir;
        this.seedDemo = seedDemo;
        this.adminUsername = adminUsername;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
        this.adminFullName = adminFullName;
        this.host = host;
        this.port = port;
        this.databaseName = databaseName;
        this.username = username;
        this.password = password;
        this.sslMode = sslMode;
        this.poolMaxSize = poolMaxSize;
        this.poolMinIdle = poolMinIdle;
        this.connectionTimeoutMs = connectionTimeoutMs;
        this.idleTimeoutMs = idleTimeoutMs;
        this.maxLifetimeMs = maxLifetimeMs;
        this.autoInit = autoInit;
        this.resetOnStart = resetOnStart;
        this.authTokenSecret = authTokenSecret;
        this.authTokenTtlHours = authTokenTtlHours;
        this.wsHost = wsHost;
        this.wsPort = wsPort;
        this.wsHeartbeatSeconds = wsHeartbeatSeconds;
        this.wsMaxMessageBytes = wsMaxMessageBytes;
        this.schedulerScanIntervalSeconds = schedulerScanIntervalSeconds;
        this.schedulerBatchSize = schedulerBatchSize;
        this.schedulerCompleteIntervalSeconds = schedulerCompleteIntervalSeconds;
        this.mailEnabled = mailEnabled;
        this.mailSmtpHost = mailSmtpHost;
        this.mailSmtpPort = mailSmtpPort;
        this.mailSmtpUser = mailSmtpUser;
        this.mailSmtpPassword = mailSmtpPassword;
        this.mailFromName = mailFromName;
        this.geminiApiKey = geminiApiKey;
        this.geminiModel = geminiModel;
        this.geminiApiBaseUrl = geminiApiBaseUrl;
        this.aiTimeoutSeconds = aiTimeoutSeconds;
        this.aiRateLimitPerMinute = aiRateLimitPerMinute;
    }

    public static DatabaseConfig load() {
        Properties props = new Properties();

        try (InputStream in = DatabaseConfig.class.getClassLoader().getResourceAsStream(DEFAULT_RESOURCE)) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Không thể đọc resource " + DEFAULT_RESOURCE, e);
        }

        Path externalFile = Path.of(DEFAULT_RESOURCE);
        if (Files.isRegularFile(externalFile)) {
            try (InputStream in = Files.newInputStream(externalFile)) {
                props.load(in);
            } catch (IOException e) {
                throw new IllegalStateException("Không thể đọc file cấu hình " + externalFile.toAbsolutePath(), e);
            }
        }

        return fromSources(props, System.getenv());
    }

    public static DatabaseConfig fromSources(Properties props, Map<String, String> env) {
        String appEnv = resolve(env, "APP_ENV", props.getProperty("app.env", "development")).toLowerCase();
        boolean isProd = "production".equals(appEnv);

        String wsHost = resolve(env, "WS_HOST", props.getProperty("ws.host", "0.0.0.0"));
        String serverHost = resolve(env, "SERVER_HOST", props.getProperty("server.host", wsHost));

        int wsPort = Integer.parseInt(resolve(env, "WS_PORT", props.getProperty("ws.port", "8887")));
        String portRaw = firstNonBlank(
                env.get("PORT"),
                env.get("SERVER_PORT"),
                props.getProperty("server.port"),
                "8080"
        );
        int serverPort = Integer.parseInt(portRaw);

        String originsRaw = resolve(env, "ALLOWED_ORIGINS", props.getProperty("security.allowedOrigins", ""));
        List<String> allowedOrigins = Arrays.stream(originsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        String trustProxyDefault = isProd ? "true" : props.getProperty("security.trustProxy", "false");
        boolean trustProxy = Boolean.parseBoolean(resolve(env, "TRUST_PROXY", trustProxyDefault));

        String webDistDir = resolve(env, "WEB_DIST_DIR", props.getProperty("web.distDir", ""));
        boolean seedDemo = Boolean.parseBoolean(resolve(env, "DB_SEED_DEMO", props.getProperty("db.seedDemo", "false")));

        String adminUsername = resolve(env, "ADMIN_USERNAME", "");
        String adminEmail = resolve(env, "ADMIN_EMAIL", "");
        String adminPassword = resolve(env, "ADMIN_PASSWORD", "");
        String adminFullName = resolve(env, "ADMIN_FULL_NAME", "Quản trị viên");

        String host = resolve(env, "DB_HOST", props.getProperty("db.host", "localhost"));
        int port = Integer.parseInt(resolve(env, "DB_PORT", props.getProperty("db.port", "5432")));
        String dbName = resolve(env, "DB_NAME", props.getProperty("db.name", "group_scheduler_db"));
        String user = resolve(env, "DB_USER", props.getProperty("db.user", "teamalarm"));
        String pass = resolve(env, "DB_PASSWORD", props.getProperty("db.password", "123456"));
        String sslMode = resolve(env, "DB_SSLMODE", props.getProperty("db.sslmode", "prefer"));

        String databaseUrl = env.get("DATABASE_URL");
        if (databaseUrl != null && !databaseUrl.isBlank()) {
            ParsedDbUrl parsed = parseDatabaseUrl(databaseUrl.trim());
            host = parsed.host();
            port = parsed.port();
            dbName = parsed.databaseName();
            if (parsed.username() != null) {
                user = parsed.username();
            }
            if (parsed.password() != null) {
                pass = parsed.password();
            }
            sslMode = parsed.sslMode();
        }

        int maxSize = Integer.parseInt(resolve(env, "DB_POOL_MAX_SIZE", props.getProperty("db.pool.maxSize", "10")));
        int minIdle = Integer.parseInt(resolve(env, "DB_POOL_MIN_IDLE", props.getProperty("db.pool.minIdle", "2")));
        long connTimeout = Long.parseLong(resolve(env, "DB_POOL_CONNECTION_TIMEOUT_MS", props.getProperty("db.pool.connectionTimeoutMs", "5000")));
        long idleTimeout = Long.parseLong(resolve(env, "DB_POOL_IDLE_TIMEOUT_MS", props.getProperty("db.pool.idleTimeoutMs", "300000")));
        long maxLifetime = Long.parseLong(resolve(env, "DB_POOL_MAX_LIFETIME_MS", props.getProperty("db.pool.maxLifetimeMs", "1800000")));

        boolean autoInit = Boolean.parseBoolean(resolve(env, "DB_AUTO_INIT", props.getProperty("db.autoInit", "true")));
        boolean resetOnStart = Boolean.parseBoolean(resolve(env, "DB_RESET_ON_START", props.getProperty("db.resetOnStart", "false")));

        String authTokenSecret = resolve(env, "AUTH_TOKEN_SECRET", props.getProperty("auth.tokenSecret", DEFAULT_DEV_SECRET));
        long authTokenTtlHours = Long.parseLong(resolve(env, "AUTH_TOKEN_TTL_HOURS", props.getProperty("auth.tokenTtlHours", "168")));

        int wsHeartbeatSeconds = Integer.parseInt(resolve(env, "WS_HEARTBEAT_SECONDS", props.getProperty("ws.heartbeatSeconds", "30")));
        int wsMaxMessageBytes = Integer.parseInt(resolve(env, "WS_MAX_MESSAGE_BYTES", props.getProperty("ws.maxMessageBytes", "65536")));

        long schedulerScanIntervalSeconds = Long.parseLong(
                resolve(env, "SCHEDULER_SCAN_INTERVAL_SECONDS", props.getProperty("scheduler.scanIntervalSeconds", "5")));
        int schedulerBatchSize = Integer.parseInt(
                resolve(env, "SCHEDULER_BATCH_SIZE", props.getProperty("scheduler.batchSize", "50")));
        long schedulerCompleteIntervalSeconds = Long.parseLong(
                resolve(env, "SCHEDULER_COMPLETE_INTERVAL_SECONDS", props.getProperty("scheduler.completeIntervalSeconds", "60")));

        boolean mailEnabled = Boolean.parseBoolean(resolve(env, "MAIL_ENABLED", props.getProperty("mail.enabled", "false")));
        String mailSmtpHost = resolve(env, "MAIL_SMTP_HOST", props.getProperty("mail.smtp.host", "smtp.gmail.com"));
        int mailSmtpPort = Integer.parseInt(resolve(env, "MAIL_SMTP_PORT", props.getProperty("mail.smtp.port", "587")));
        String mailSmtpUser = resolve(env, "MAIL_SMTP_USER", props.getProperty("mail.smtp.user", ""));
        String mailSmtpPassword = resolve(env, "MAIL_SMTP_PASSWORD", props.getProperty("mail.smtp.password", ""));
        String mailFromName = resolve(env, "MAIL_FROM_NAME", props.getProperty("mail.fromName", "TeamAlarm"));

        String geminiApiKey = resolve(env, "GEMINI_API_KEY", props.getProperty("ai.gemini.apiKey", ""));
        String geminiModel = resolve(env, "GEMINI_MODEL", props.getProperty("ai.gemini.model", "gemini-2.5-flash"));
        if (geminiModel.isBlank()) {
            geminiModel = "gemini-2.5-flash";
        }
        String geminiApiBaseUrl = resolve(env, "GEMINI_API_BASE_URL",
                props.getProperty("ai.gemini.baseUrl", "https://generativelanguage.googleapis.com"));
        if (geminiApiBaseUrl.isBlank()) {
            geminiApiBaseUrl = "https://generativelanguage.googleapis.com";
        }
        int rawAiTimeout = Integer.parseInt(resolve(env, "AI_TIMEOUT_SECONDS", props.getProperty("ai.timeoutSeconds", "15")));
        int aiTimeoutSeconds = Math.max(3, Math.min(60, rawAiTimeout));
        int rawAiRateLimit = Integer.parseInt(resolve(env, "AI_RATE_LIMIT_PER_MINUTE", props.getProperty("ai.rateLimitPerMinute", "15")));
        int aiRateLimitPerMinute = Math.max(1, rawAiRateLimit);

        return new DatabaseConfig(
                appEnv, serverHost, serverPort, allowedOrigins, trustProxy, webDistDir, seedDemo,
                adminUsername, adminEmail, adminPassword, adminFullName,
                host, port, dbName, user, pass, sslMode,
                maxSize, minIdle, connTimeout, idleTimeout, maxLifetime,
                autoInit, resetOnStart,
                authTokenSecret, authTokenTtlHours,
                wsHost, wsPort, wsHeartbeatSeconds, wsMaxMessageBytes,
                schedulerScanIntervalSeconds, schedulerBatchSize, schedulerCompleteIntervalSeconds,
                mailEnabled, mailSmtpHost, mailSmtpPort, mailSmtpUser, mailSmtpPassword, mailFromName,
                geminiApiKey, geminiModel, geminiApiBaseUrl, aiTimeoutSeconds, aiRateLimitPerMinute
        );
    }

    /**
     * Kiểm tra ràng buộc an toàn trước khi khởi động HTTP/WS Server.
     */
    public void validateForStartup(boolean cliSeedDemo) {
        if (!isProduction()) {
            return;
        }
        if (authTokenSecret == null || authTokenSecret.isBlank()
                || authTokenSecret.length() < MIN_PROD_SECRET_LENGTH
                || DEFAULT_DEV_SECRET.equals(authTokenSecret)) {
            throw new IllegalStateException(
                    "APP_ENV=production yêu cầu AUTH_TOKEN_SECRET tối thiểu "
                            + MIN_PROD_SECRET_LENGTH
                            + " ký tự và khác khóa mặc định dev.");
        }
        if (cliSeedDemo || seedDemo) {
            throw new IllegalStateException(
                    "Không được phép nạp dữ liệu mẫu (--seed-demo / DB_SEED_DEMO=true) khi APP_ENV=production.");
        }
    }

    private record ParsedDbUrl(
            String host,
            int port,
            String databaseName,
            String username,
            String password,
            String sslMode) {
    }

    private static ParsedDbUrl parseDatabaseUrl(String rawUrl) {
        URI uri = URI.create(rawUrl);
        String scheme = uri.getScheme();
        if (!"postgres".equalsIgnoreCase(scheme) && !"postgresql".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("DATABASE_URL phải bắt đầu bằng postgres:// hoặc postgresql://");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("DATABASE_URL thiếu hostname");
        }
        int port = (uri.getPort() > 0) ? uri.getPort() : 5432;
        String path = uri.getPath();
        String dbName = (path != null && path.startsWith("/")) ? path.substring(1) : path;
        if (dbName == null || dbName.isBlank()) {
            throw new IllegalArgumentException("DATABASE_URL thiếu tên database");
        }
        dbName = URLDecoder.decode(dbName, StandardCharsets.UTF_8);

        String username = null;
        String password = null;
        String rawUserInfo = uri.getRawUserInfo();
        if (rawUserInfo != null && !rawUserInfo.isEmpty()) {
            int colon = rawUserInfo.indexOf(':');
            if (colon >= 0) {
                username = URLDecoder.decode(rawUserInfo.substring(0, colon), StandardCharsets.UTF_8);
                password = URLDecoder.decode(rawUserInfo.substring(colon + 1), StandardCharsets.UTF_8);
            } else {
                username = URLDecoder.decode(rawUserInfo, StandardCharsets.UTF_8);
            }
        }

        String sslMode = null;
        String rawQuery = uri.getRawQuery();
        if (rawQuery != null && !rawQuery.isBlank()) {
            for (String pair : rawQuery.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                    String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                    if ("sslmode".equalsIgnoreCase(k) && !v.isBlank()) {
                        sslMode = v.trim();
                    }
                }
            }
        }
        if (sslMode == null) {
            boolean local = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host);
            sslMode = local ? "prefer" : "require";
        }
        return new ParsedDbUrl(host, port, dbName, username, password, sslMode);
    }

    private static String resolve(Map<String, String> env, String envKey, String fallback) {
        String envVal = env.get(envKey);
        return (envVal != null && !envVal.isBlank()) ? envVal.trim() : (fallback != null ? fallback.trim() : "");
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    public String getAppEnv() {
        return appEnv;
    }

    public boolean isProduction() {
        return "production".equalsIgnoreCase(appEnv);
    }

    public String getServerHost() {
        return serverHost;
    }

    public int getServerPort() {
        return serverPort;
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public boolean isTrustProxy() {
        return trustProxy;
    }

    public String getWebDistDir() {
        return webDistDir;
    }

    public boolean isSeedDemo() {
        return seedDemo;
    }

    public String getAdminUsername() {
        return adminUsername;
    }

    public String getAdminEmail() {
        return adminEmail;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public String getAdminFullName() {
        return adminFullName;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getDatabaseName() {
        return databaseName;
    }

    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public String getSslMode() {
        return sslMode;
    }

    public int getPoolMaxSize() {
        return poolMaxSize;
    }

    public int getPoolMinIdle() {
        return poolMinIdle;
    }

    public long getConnectionTimeoutMs() {
        return connectionTimeoutMs;
    }

    public long getIdleTimeoutMs() {
        return idleTimeoutMs;
    }

    public long getMaxLifetimeMs() {
        return maxLifetimeMs;
    }

    public boolean isAutoInit() {
        return autoInit;
    }

    public boolean isResetOnStart() {
        return resetOnStart;
    }

    public String getAuthTokenSecret() {
        return authTokenSecret;
    }

    public long getAuthTokenTtlHours() {
        return authTokenTtlHours;
    }

    public String getWsHost() {
        return wsHost;
    }

    public int getWsPort() {
        return wsPort;
    }

    public int getWsHeartbeatSeconds() {
        return wsHeartbeatSeconds;
    }

    public int getWsMaxMessageBytes() {
        return wsMaxMessageBytes;
    }

    public long getSchedulerScanIntervalSeconds() {
        return schedulerScanIntervalSeconds;
    }

    public int getSchedulerBatchSize() {
        return schedulerBatchSize;
    }

    public long getSchedulerCompleteIntervalSeconds() {
        return schedulerCompleteIntervalSeconds;
    }

    public boolean isMailEnabled() {
        return mailEnabled;
    }

    public String getMailSmtpHost() {
        return mailSmtpHost;
    }

    public int getMailSmtpPort() {
        return mailSmtpPort;
    }

    public String getMailSmtpUser() {
        return mailSmtpUser;
    }

    public String getMailSmtpPassword() {
        return mailSmtpPassword;
    }

    public String getMailFromName() {
        return mailFromName;
    }

    public String getGeminiApiKey() {
        return geminiApiKey;
    }

    public String getGeminiModel() {
        return geminiModel;
    }

    public String getGeminiApiBaseUrl() {
        return geminiApiBaseUrl;
    }

    public int getAiTimeoutSeconds() {
        return aiTimeoutSeconds;
    }

    public int getAiRateLimitPerMinute() {
        return aiRateLimitPerMinute;
    }

    public boolean isAiEnabled() {
        return geminiApiKey != null && !geminiApiKey.isBlank();
    }

    public String getJdbcUrl() {
        return String.format("jdbc:postgresql://%s:%d/%s?sslmode=%s", host, port, databaseName, sslMode);
    }
}
