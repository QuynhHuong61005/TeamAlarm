package com.mycompany.teamalarm;

import com.mycompany.teamalarm.ai.GeminiClient;
import com.mycompany.teamalarm.ai.HttpGeminiClient;
import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupInviteLinkDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.PasswordResetOtpDao;
import com.mycompany.teamalarm.dao.TaskAlarmDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.TaskReminderDao;
import com.mycompany.teamalarm.dao.UserAvatarDao;
import com.mycompany.teamalarm.dao.UserCalendarFeedDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.dao.UserPreferencesDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.mail.SmtpEmailService;
import com.mycompany.teamalarm.scheduler.ReminderScheduler;
import com.mycompany.teamalarm.security.AiRateLimiter;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.security.OriginValidator;
import com.mycompany.teamalarm.security.TokenManager;
import com.mycompany.teamalarm.service.AiAssistantService;
import com.mycompany.teamalarm.service.AiEventService;
import com.mycompany.teamalarm.service.AlarmService;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.AvatarService;
import com.mycompany.teamalarm.service.CalendarIcsService;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.FreeBusyService;
import com.mycompany.teamalarm.service.GroupInviteLinkService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.MeetingPollService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.service.TaskAlarmService;
import com.mycompany.teamalarm.service.TaskService;
import com.mycompany.teamalarm.service.UserPreferenceService;
import com.mycompany.teamalarm.web.TeamAlarmHttpServer;
import com.mycompany.teamalarm.ws.SessionRegistry;
import com.mycompany.teamalarm.ws.WsMessageDispatcher;
import com.mycompany.teamalarm.ws.WsRealtimePublisher;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Điểm khởi chạy hợp nhất của hệ thống TeamAlarm (1 cổng duy nhất cho React SPA + REST API + WebSocket /ws).
 * Tham số dòng lệnh:
 *   --reset-db    : Xóa sạch bảng cũ và khởi tạo lại 14 bảng chuẩn 3NF.
 *   --seed-demo   : Nạp dữ liệu mẫu demo (chỉ được phép ở môi trường development).
 *   --health-only : Chỉ kiểm tra kết nối PostgreSQL & schema 3NF rồi thoát.
 */
public class TeamAlarm {

    private static final Logger LOG = LoggerFactory.getLogger(TeamAlarm.class);

    public static void main(String[] args) {
        List<String> argList = Arrays.asList(args);
        boolean resetDb = argList.contains("--reset-db");
        boolean seedDemo = argList.contains("--seed-demo");
        boolean healthOnly = argList.contains("--health-only");

        System.out.println("============================================================");
        System.out.println("  TeamAlarm Web Server - PostgreSQL 3NF + Javalin 6 + WS");
        System.out.println("============================================================");

        DatabaseManager db = null;
        try {
            DatabaseConfig cfg = DatabaseConfig.load();
            cfg.validateForStartup(seedDemo);

            db = DatabaseManager.getInstance();
            System.out.println("APP_ENV  : " + cfg.getAppEnv());
            System.out.println("JDBC URL : " + cfg.getJdbcUrl());
            System.out.println("DB User  : " + cfg.getUsername());

            // 1. Tự động kiểm tra / khởi tạo schema 3NF (+ bootstrap SUPER_ADMIN nếu có ADMIN_* env)
            DatabaseInitializer.initialize(db, resetDb, seedDemo);

            // 2. Báo cáo Health Check PostgreSQL
            printHealthReport(db);

            if (healthOnly) {
                db.close();
                return;
            }

            // 3. Đấu nối toàn bộ tầng DAO -> Service -> Security -> HTTP/WS Server
            UserDao userDao = new UserDao(db);
            GroupRoleDao roleDao = new GroupRoleDao(db);
            GroupDao groupDao = new GroupDao(db);
            GroupInvitationDao invitationDao = new GroupInvitationDao(db);
            EventDao eventDao = new EventDao(db);
            EventParticipantDao participantDao = new EventParticipantDao(db);
            EventReminderDao reminderDao = new EventReminderDao(db);
            NotificationDao notificationDao = new NotificationDao(db);
            AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);
            MeetingPollDao meetingPollDao = new MeetingPollDao(db);

            PermissionGuard permissionGuard = new PermissionGuard(groupDao);
            TokenManager tokenManager = new TokenManager(cfg.getAuthTokenSecret(), cfg.getAuthTokenTtlHours());
            AuthRateLimiter rateLimiter = new AuthRateLimiter();
            OriginValidator originValidator = new OriginValidator(cfg.getAllowedOrigins(), cfg.isProduction());

            SessionRegistry sessionRegistry = new SessionRegistry();
            NotificationService notificationService = new NotificationService(notificationDao);
            WsRealtimePublisher realtimePublisher = new WsRealtimePublisher(sessionRegistry, notificationService);
            EmailSender emailSender = new SmtpEmailService(cfg);

            AuthService authService = new AuthService(
                    db, userDao, tokenManager, permissionGuard,
                    new PasswordResetOtpDao(db), emailSender, cfg.getAuthTokenSecret(),
                    cfg.isProduction(), 10, groupDao, realtimePublisher);
            AvatarService avatarService = new AvatarService(
                    db, userDao, new UserAvatarDao(db), groupDao, realtimePublisher);
            GroupService groupService = new GroupService(
                    db, userDao, roleDao, groupDao, invitationDao, participantDao,
                    notificationDao, permissionGuard, realtimePublisher, alarmFiringDao, meetingPollDao, sessionRegistry);
            EventService eventService = new EventService(
                    db, eventDao, participantDao, reminderDao, groupDao,
                    notificationDao, permissionGuard, realtimePublisher, alarmFiringDao, sessionRegistry);
            FreeBusyService freeBusyService = new FreeBusyService(
                    db, eventService, groupDao, userDao, permissionGuard);
            AlarmService alarmService = new AlarmService(
                    db, alarmFiringDao, eventDao, groupDao, userDao,
                    notificationDao, permissionGuard, realtimePublisher, sessionRegistry, emailSender);
            MeetingPollService meetingPollService = new MeetingPollService(
                    db, meetingPollDao, eventDao, participantDao, reminderDao,
                    groupDao, notificationDao, permissionGuard, realtimePublisher);
            TaskDao taskDao = new TaskDao(db);
            TaskReminderDao taskReminderDao = new TaskReminderDao(db);
            TaskAlarmDao taskAlarmDao = new TaskAlarmDao(db);
            TaskService taskService = new TaskService(
                    db, taskDao, taskReminderDao, taskAlarmDao, eventDao, participantDao,
                    reminderDao, groupDao, notificationDao, permissionGuard, realtimePublisher);
            TaskAlarmService taskAlarmService = new TaskAlarmService(
                    db, taskAlarmDao, taskDao, taskReminderDao, groupDao, userDao,
                    notificationDao, permissionGuard, realtimePublisher, emailSender);

            GroupInviteLinkService inviteLinkService = new GroupInviteLinkService(
                    db, new GroupInviteLinkDao(db), groupDao, participantDao, userDao,
                    notificationDao, permissionGuard, realtimePublisher);
            UserPreferenceService preferenceService = new UserPreferenceService(
                    new UserPreferencesDao(db), realtimePublisher);
            CalendarIcsService calendarIcsService = new CalendarIcsService(
                    db, eventDao, reminderDao, groupDao, userDao,
                    new UserCalendarFeedDao(db), permissionGuard, eventService);

            WsMessageDispatcher dispatcher = new WsMessageDispatcher(
                    authService, groupService, eventService, freeBusyService, notificationService,
                    sessionRegistry, rateLimiter, alarmService, meetingPollService,
                    taskService, taskAlarmService);
            dispatcher.setGroupInviteLinkService(inviteLinkService);
            dispatcher.setUserPreferenceService(preferenceService);

            ReminderScheduler reminderScheduler = new ReminderScheduler(
                    db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                    realtimePublisher, emailSender, alarmFiringDao, meetingPollDao, sessionRegistry,
                    cfg.getSchedulerScanIntervalSeconds(),
                    cfg.getSchedulerBatchSize(),
                    cfg.getSchedulerCompleteIntervalSeconds());

            AiRateLimiter aiRateLimiter = new AiRateLimiter(cfg.getAiRateLimitPerMinute());
            GeminiClient geminiClient = cfg.isAiEnabled()
                    ? new HttpGeminiClient(
                            cfg.getGeminiApiBaseUrl(),
                            cfg.getGeminiModel(),
                            cfg.getGeminiApiKey(),
                            cfg.getAiTimeoutSeconds())
                    : null;
            AiEventService aiEventService = new AiEventService(
                    db, eventDao, reminderDao, groupDao, permissionGuard,
                    aiRateLimiter, geminiClient, cfg.isAiEnabled(), cfg.isMailEnabled());
            AiAssistantService aiAssistantService = new AiAssistantService(
                    db, eventService, eventDao, taskDao, groupDao, permissionGuard,
                    aiRateLimiter, geminiClient, cfg.isAiEnabled());

            TeamAlarmHttpServer httpServer = new TeamAlarmHttpServer(
                    cfg, db, authService, dispatcher, sessionRegistry, rateLimiter, originValidator,
                    aiEventService, avatarService);
            httpServer.setUpgradeServices(
                    inviteLinkService, calendarIcsService, preferenceService, aiAssistantService);

            CountDownLatch shutdownLatch = new CountDownLatch(1);
            DatabaseManager finalDb = db;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                LOG.info("Đang tắt TeamAlarm Server...");
                try {
                    reminderScheduler.stop();
                    emailSender.shutdown();
                    httpServer.stop();
                } finally {
                    finalDb.close();
                    shutdownLatch.countDown();
                }
            }, "teamalarm-shutdown"));

            httpServer.start(cfg.getServerHost(), cfg.getServerPort());
            reminderScheduler.start();

            System.out.printf("Server đang chạy tại: http://%s:%d (WebSocket: /ws, heartbeat=%ds, maxFrame=%d bytes)%n",
                    cfg.getServerHost(), httpServer.getPort(),
                    cfg.getWsHeartbeatSeconds(), cfg.getWsMaxMessageBytes());
            System.out.printf("ReminderScheduler: scan=%ds, batch=%d, autoComplete=%ds, mailEnabled=%s%n",
                    cfg.getSchedulerScanIntervalSeconds(), cfg.getSchedulerBatchSize(),
                    cfg.getSchedulerCompleteIntervalSeconds(), cfg.isMailEnabled());
            System.out.printf("AI Assistant: enabled=%s%s%n",
                    cfg.isAiEnabled(),
                    cfg.isAiEnabled() ? " (model=" + cfg.getGeminiModel() + ", rateLimit=" + cfg.getAiRateLimitPerMinute() + "/min)" : "");
            System.out.println("Nhấn Ctrl+C để dừng server.");
            System.out.println("============================================================");

            shutdownLatch.await();
        } catch (SQLException | RuntimeException e) {
            System.err.println("[ERROR] Lỗi khởi động TeamAlarm: " + e.getMessage());
            if (db != null) {
                db.close();
            }
            System.exit(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (db != null) {
                db.close();
            }
        }
    }

    private static void printHealthReport(DatabaseManager db) throws SQLException {
        DatabaseManager.HealthCheckResult health = db.checkHealth();
        System.out.println("------------------------------------------------------------");
        System.out.println("[OK] Kết nối PostgreSQL thành công!");
        System.out.println(" - Database     : " + health.databaseName());
        System.out.println(" - Current User : " + health.currentUser());
        System.out.println(" - PG Version   : " + health.serverVersion());
        System.out.printf(" - HikariCP Pool: total=%d, active=%d, idle=%d%n",
                health.totalConnections(), health.activeConnections(), health.idleConnections());

        if (health.isSchemaReady()) {
            int totalTables = DatabaseManager.REQUIRED_TABLES.size();
            System.out.printf(" - Trạng thái   : Đủ %d/%d bảng chuẩn 3NF%n", totalTables, totalTables);
            System.out.println(" - Thống kê dữ liệu hiện có:");
            for (Map.Entry<String, Long> entry : health.tableRowCounts().entrySet()) {
                System.out.printf("     + %-20s : %d dòng%n", entry.getKey(), entry.getValue());
            }
        } else {
            System.out.println("[WARN] Còn thiếu bảng: " + health.missingTables());
        }
        System.out.println("============================================================");
    }
}
