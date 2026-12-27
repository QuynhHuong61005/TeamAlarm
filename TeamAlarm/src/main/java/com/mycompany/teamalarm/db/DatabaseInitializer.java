package com.mycompany.teamalarm.db;

import com.mycompany.teamalarm.config.DatabaseConfig;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.model.SystemRole;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.util.PasswordUtil;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tự động kiểm tra và khởi tạo 14 bảng chuẩn 3NF cho group_scheduler_db.
 * - Mặc định (production & dev thường): chỉ tạo schema.sql, KHÔNG nạp dữ liệu mẫu.
 * - Chế độ demo (--seed-demo hoặc DB_SEED_DEMO=true ở development): nạp thêm seed.sql.
 * - Nếu DB chưa có SUPER_ADMIN và có đủ ADMIN_USERNAME / ADMIN_EMAIL / ADMIN_PASSWORD:
 *   tự tạo tài khoản quản trị đầu tiên (idempotent).
 */
public final class DatabaseInitializer {

    private static final Logger LOG = LoggerFactory.getLogger(DatabaseInitializer.class);

    private DatabaseInitializer() {
    }

    public static void initialize(DatabaseManager db, boolean forceReset) throws SQLException {
        initialize(db, forceReset, false);
    }

    public static void initialize(DatabaseManager db, boolean forceReset, boolean seedDemo) throws SQLException {
        DatabaseConfig cfg = db.getConfig();
        boolean shouldReset = forceReset || cfg.isResetOnStart();
        boolean shouldSeed = (seedDemo || cfg.isSeedDemo()) && !cfg.isProduction();

        if ((seedDemo || cfg.isSeedDemo()) && cfg.isProduction()) {
            throw new IllegalStateException("Không được phép nạp dữ liệu mẫu khi APP_ENV=production.");
        }

        if (shouldReset) {
            LOG.warn("Đang thực thi chế độ RESET CSDL: xóa toàn bộ bảng cũ và khởi tạo lại 14 bảng 3NF (seedDemo={})...", shouldSeed);
            db.inTransaction(conn -> {
                int dropped = SqlScriptRunner.executeScript(conn, "drop_all.sql");
                int created = SqlScriptRunner.executeScript(conn, "schema.sql");
                int seeded = shouldSeed ? SqlScriptRunner.executeScript(conn, "seed.sql") : 0;
                LOG.info("Reset hoàn tất (drop={} lệnh, schema={} lệnh, seed={} lệnh).", dropped, created, seeded);
                return null;
            });
            bootstrapSuperAdminIfConfigured(db, cfg);
            return;
        }

        if (!cfg.isAutoInit()) {
            LOG.info("db.autoInit=false, bỏ qua bước tự động khởi tạo schema.");
            bootstrapSuperAdminIfConfigured(db, cfg);
            return;
        }

        db.inTransaction(conn -> {
            List<String> existing = db.listPublicTables(conn);

            // Trường hợp 1: Database mới tinh chưa có bảng nào
            if (existing.isEmpty()) {
                LOG.info("Database '{}' đang trống. Đang chạy schema.sql (seedDemo={})...",
                        cfg.getDatabaseName(), shouldSeed);
                int created = SqlScriptRunner.executeScript(conn, "schema.sql");
                int seeded = shouldSeed ? SqlScriptRunner.executeScript(conn, "seed.sql") : 0;
                LOG.info("Khởi tạo tự động hoàn tất (schema={} lệnh, seed={} lệnh).", created, seeded);
                return null;
            }

            // Trường hợp 2: Kiểm tra schema có tương thích chuẩn 3NF không
            boolean missingAnyRequired = !existing.containsAll(DatabaseManager.REQUIRED_TABLES);
            if (missingAnyRequired) {
                if (!isCompatibleWith3NfSchema(conn, existing)) {
                    throw new SQLException(
                            "Phát hiện bảng từ thiết kế cũ không tương thích chuẩn 3NF mới trong database '"
                                    + cfg.getDatabaseName()
                                    + "'. Hãy chạy một lần với tham số '--reset-db' để làm mới sang 14 bảng chuẩn 3NF.");
                }
                LOG.info("Phát hiện thiếu một số bảng 3NF. Đang bổ sung qua schema.sql...");
                SqlScriptRunner.executeScript(conn, "schema.sql");
                ensureRecurrenceColumns(conn);
                ensureTaskSchemaUpgrades(conn);
                ensureNotificationTypesConstraint(conn);
                ensureMeetingUrlColumns(conn);
                if (shouldSeed) {
                    SqlScriptRunner.executeScript(conn, "seed.sql");
                }
            } else {
                LOG.info("Đã xác nhận đủ {} bảng chuẩn 3NF hiện có (giữ nguyên toàn bộ dữ liệu).",
                        DatabaseManager.REQUIRED_TABLES.size());
                ensureRecurrenceColumns(conn);
                ensureTaskSchemaUpgrades(conn);
                ensureNotificationTypesConstraint(conn);
                ensureMeetingUrlColumns(conn);
                if (shouldSeed) {
                    LOG.info("Đang nạp dữ liệu mẫu demo (seed.sql)...");
                    SqlScriptRunner.executeScript(conn, "seed.sql");
                }
            }
            return null;
        });

        bootstrapSuperAdminIfConfigured(db, cfg);
    }

    /**
     * Tạo tài khoản SUPER_ADMIN đầu tiên nếu DB chưa có quản trị viên nào và các biến ADMIN_* được cấu hình.
     * Trả về true nếu vừa tạo mới, false nếu bỏ qua (đã tồn tại SUPER_ADMIN hoặc thiếu biến cấu hình).
     */
    public static boolean bootstrapSuperAdminIfConfigured(DatabaseManager db, DatabaseConfig cfg) throws SQLException {
        String username = cfg.getAdminUsername();
        String email = cfg.getAdminEmail();
        String password = cfg.getAdminPassword();
        String fullName = (cfg.getAdminFullName() == null || cfg.getAdminFullName().isBlank())
                ? "Quản trị viên"
                : cfg.getAdminFullName().trim();

        if (isBlank(username) || isBlank(email) || isBlank(password)) {
            return false;
        }

        UserDao userDao = new UserDao(db);
        Boolean created = db.inTransaction(conn -> {
            if (userDao.countBySystemRole(conn, SystemRole.SUPER_ADMIN) > 0) {
                return false;
            }
            if (userDao.findByUsername(conn, username).isPresent()
                    || userDao.findByEmail(conn, email).isPresent()) {
                LOG.warn("Không thể tự tạo SUPER_ADMIN vì username '{}' hoặc email '{}' đã tồn tại.", username, email);
                return false;
            }
            User admin = new User(username.trim(), email.trim(), PasswordUtil.hash(password), fullName);
            admin.setSystemRole(SystemRole.SUPER_ADMIN);
            admin.setStatus(UserStatus.ACTIVE);
            userDao.insert(conn, admin);
            LOG.info("Đã khởi tạo tài khoản SUPER_ADMIN đầu tiên: '{}'", username.trim());
            return true;
        });
        return Boolean.TRUE.equals(created);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean isCompatibleWith3NfSchema(Connection conn, List<String> existingTables) throws SQLException {
        if (existingTables.contains("group_members") && !hasColumn(conn, "group_members", "role_code")) {
            return false;
        }
        if (existingTables.contains("events") && !hasColumn(conn, "events", "version")) {
            return false;
        }
        if (existingTables.contains("notifications") && !hasColumn(conn, "notifications", "is_delivered")) {
            return false;
        }
        return true;
    }

    private static void ensureRecurrenceColumns(Connection conn) throws SQLException {
        String[] ddlStatements = {
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS recurrence_rule TEXT NULL",
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS recurrence_until TIMESTAMPTZ NULL",
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS recurrence_timezone VARCHAR(64) NULL",
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS parent_event_id BIGINT NULL REFERENCES events(id) ON DELETE CASCADE",
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS recurrence_instance_start TIMESTAMPTZ NULL",
            """
            CREATE UNIQUE INDEX IF NOT EXISTS uq_events_parent_instance
                ON events (parent_event_id, recurrence_instance_start)
                WHERE parent_event_id IS NOT NULL
            """,
            """
            CREATE INDEX IF NOT EXISTS idx_events_parent_id
                ON events (parent_event_id)
                WHERE parent_event_id IS NOT NULL
            """,
            """
            CREATE INDEX IF NOT EXISTS idx_events_recurrence_master
                ON events (group_id, start_time)
                WHERE recurrence_rule IS NOT NULL AND parent_event_id IS NULL
            """,
            """
            CREATE INDEX IF NOT EXISTS idx_events_personal_recurrence_master
                ON events (created_by, start_time)
                WHERE group_id IS NULL AND recurrence_rule IS NOT NULL AND parent_event_id IS NULL
            """
        };
        for (String ddl : ddlStatements) {
            try (PreparedStatement ps = conn.prepareStatement(ddl)) {
                ps.execute();
            }
        }
        String checkConstraintSql = """
                SELECT 1 FROM pg_constraint
                WHERE conname = 'chk_events_recurrence_shape'
                  AND conrelid = 'events'::regclass
                """;
        boolean hasConstraint;
        try (PreparedStatement ps = conn.prepareStatement(checkConstraintSql);
             ResultSet rs = ps.executeQuery()) {
            hasConstraint = rs.next();
        }
        if (!hasConstraint) {
            String addConstraintSql = """
                    ALTER TABLE events
                    ADD CONSTRAINT chk_events_recurrence_shape CHECK (
                        (parent_event_id IS NULL AND recurrence_instance_start IS NULL)
                        OR (parent_event_id IS NOT NULL AND recurrence_instance_start IS NOT NULL AND recurrence_rule IS NULL)
                    )
                    """;
            try (PreparedStatement ps = conn.prepareStatement(addConstraintSql)) {
                ps.execute();
            }
        }
    }

    private static void ensureTaskSchemaUpgrades(Connection conn) throws SQLException {
        if (!hasColumn(conn, "notifications", "task_id")) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "ALTER TABLE notifications ADD COLUMN IF NOT EXISTS task_id BIGINT NULL REFERENCES tasks(id) ON DELETE SET NULL")) {
                ps.execute();
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "CREATE INDEX IF NOT EXISTS idx_notifications_task_id ON notifications (task_id) WHERE task_id IS NOT NULL")) {
            ps.execute();
        }
    }

    private static void ensureNotificationTypesConstraint(Connection conn) throws SQLException {
        String checkSql = """
                SELECT pg_get_constraintdef(oid)
                FROM pg_constraint
                WHERE conname = 'chk_notifications_type'
                  AND conrelid = 'notifications'::regclass
                """;
        String def = null;
        try (PreparedStatement ps = conn.prepareStatement(checkSql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                def = rs.getString(1);
            }
        }
        if (def != null && def.contains("ALARM_PING") && def.contains("POLL_CREATED")
                && def.contains("POLL_CLOSED") && def.contains("POLL_FINALIZED")
                && def.contains("TASK_ASSIGNED") && def.contains("TASK_UPDATED")
                && def.contains("TASK_COMPLETED") && def.contains("TASK_REMINDER")
                && def.contains("TASK_OVERDUE") && def.contains("TASK_PING")
                && def.contains("TASK_UNASSIGNED")) {
            return;
        }
        try (PreparedStatement drop = conn.prepareStatement(
                "ALTER TABLE notifications DROP CONSTRAINT IF EXISTS chk_notifications_type")) {
            drop.execute();
        }
        String addSql = """
                ALTER TABLE notifications
                ADD CONSTRAINT chk_notifications_type CHECK (
                    type IN (
                        'REMINDER', 'ALARM_PING',
                        'EVENT_CREATED', 'EVENT_UPDATED', 'EVENT_CANCELLED',
                        'GROUP_INVITE', 'ROLE_CHANGED',
                        'POLL_CREATED', 'POLL_CLOSED', 'POLL_FINALIZED',
                        'TASK_ASSIGNED', 'TASK_UPDATED', 'TASK_COMPLETED',
                        'TASK_REMINDER', 'TASK_OVERDUE', 'TASK_PING', 'TASK_UNASSIGNED',
                        'SYSTEM'
                    )
                )
                """;
        try (PreparedStatement add = conn.prepareStatement(addSql)) {
            add.execute();
        }
    }

    private static void ensureMeetingUrlColumns(Connection conn) throws SQLException {
        String[] ddlStatements = {
            "ALTER TABLE events ADD COLUMN IF NOT EXISTS meeting_url TEXT NULL",
            "ALTER TABLE meeting_polls ADD COLUMN IF NOT EXISTS meeting_url TEXT NULL"
        };
        for (String ddl : ddlStatements) {
            try (PreparedStatement ps = conn.prepareStatement(ddl)) {
                ps.execute();
            }
        }
    }

    private static boolean hasColumn(Connection conn, String tableName, String columnName) throws SQLException {
        String sql = "SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = ? AND column_name = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            ps.setString(2, columnName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
}
