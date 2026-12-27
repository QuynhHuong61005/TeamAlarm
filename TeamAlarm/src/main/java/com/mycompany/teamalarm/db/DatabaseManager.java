package com.mycompany.teamalarm.db;

import com.mycompany.teamalarm.config.DatabaseConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Quản lý HikariCP Connection Pool tập trung cho toàn bộ Backend TeamAlarm
 * (phục vụ đồng thời các luồng WebSocket Handler và Reminder Scheduler).
 */
public final class DatabaseManager implements AutoCloseable {

    public static final List<String> REQUIRED_TABLES = List.of(
            "users",
            "group_roles",
            "groups",
            "group_members",
            "group_invitations",
            "events",
            "event_participants",
            "event_reminders",
            "notifications",
            "alarm_firings",
            "alarm_recipient_states",
            "meeting_polls",
            "meeting_poll_options",
            "meeting_poll_votes",
            "tasks",
            "task_checklist_items",
            "task_reminders",
            "task_alarm_firings",
            "task_alarm_recipient_states",
            "password_reset_otps",
            "user_avatars",
            "group_invite_links",
            "user_calendar_feeds",
            "user_preferences"
    );

    private static volatile DatabaseManager instance;

    private final DatabaseConfig config;
    private final HikariDataSource dataSource;

    private DatabaseManager(DatabaseConfig config) {
        this.config = config;
        this.dataSource = createHikariDataSource(config);
        Runtime.getRuntime().addShutdownHook(new Thread(this::close, "teamalarm-db-shutdown"));
    }

    public static DatabaseManager getInstance() {
        if (instance == null) {
            synchronized (DatabaseManager.class) {
                if (instance == null) {
                    instance = new DatabaseManager(DatabaseConfig.load());
                }
            }
        }
        return instance;
    }

    private static HikariDataSource createHikariDataSource(DatabaseConfig cfg) {
        HikariConfig hc = new HikariConfig();
        hc.setPoolName("TeamAlarm-HikariPool");
        hc.setJdbcUrl(cfg.getJdbcUrl());
        hc.setUsername(cfg.getUsername());
        hc.setPassword(cfg.getPassword());

        hc.setMaximumPoolSize(cfg.getPoolMaxSize());
        hc.setMinimumIdle(cfg.getPoolMinIdle());
        hc.setConnectionTimeout(cfg.getConnectionTimeoutMs());
        hc.setIdleTimeout(cfg.getIdleTimeoutMs());
        hc.setMaxLifetime(cfg.getMaxLifetimeMs());

        hc.addDataSourceProperty("ApplicationName", "TeamAlarm-Backend");
        hc.addDataSourceProperty("reWriteBatchedInserts", "true");
        hc.addDataSourceProperty("prepareThreshold", "0");

        return new HikariDataSource(hc);
    }

    public DatabaseConfig getConfig() {
        return config;
    }

    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    /**
     * Thực thi nhiều câu lệnh SQL trong một Transaction nguyên tử (tự động commit / rollback).
     */
    public <T> T inTransaction(SqlWork<T> work) throws SQLException {
        try (Connection conn = getConnection()) {
            boolean prevAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.execute(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                throw ex;
            } finally {
                conn.setAutoCommit(prevAutoCommit);
            }
        }
    }

    public List<String> listPublicTables(Connection conn) throws SQLException {
        List<String> tables = new ArrayList<>();
        String sql = "SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE' "
                + "ORDER BY table_name";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        return tables;
    }

    /**
     * Kiểm tra tổng thể kết nối PostgreSQL, trạng thái HikariCP Pool, 14 bảng chuẩn 3NF và số bản ghi.
     */
    public HealthCheckResult checkHealth() throws SQLException {
        try (Connection conn = getConnection()) {
            String serverVersion;
            String currentDb;
            String currentUser;

            try (PreparedStatement ps = conn.prepareStatement("SELECT version(), current_database(), current_user");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                serverVersion = rs.getString(1);
                currentDb = rs.getString(2);
                currentUser = rs.getString(3);
            }

            List<String> existingTables = listPublicTables(conn);
            List<String> missingTables = new ArrayList<>();
            for (String req : REQUIRED_TABLES) {
                if (!existingTables.contains(req)) {
                    missingTables.add(req);
                }
            }

            Map<String, Long> tableCounts = new LinkedHashMap<>();
            if (missingTables.isEmpty()) {
                for (String table : REQUIRED_TABLES) {
                    try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table);
                         ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        tableCounts.put(table, rs.getLong(1));
                    }
                }
            }

            HikariPoolMXBean poolBean = dataSource.getHikariPoolMXBean();
            int active = (poolBean != null) ? poolBean.getActiveConnections() : -1;
            int idle = (poolBean != null) ? poolBean.getIdleConnections() : -1;
            int total = (poolBean != null) ? poolBean.getTotalConnections() : -1;

            return new HealthCheckResult(
                    currentDb,
                    currentUser,
                    serverVersion,
                    existingTables,
                    missingTables,
                    tableCounts,
                    active,
                    idle,
                    total
            );
        }
    }

    @Override
    public void close() {
        if (!dataSource.isClosed()) {
            dataSource.close();
        }
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T execute(Connection conn) throws SQLException;
    }

    public record HealthCheckResult(
            String databaseName,
            String currentUser,
            String serverVersion,
            List<String> existingTables,
            List<String> missingTables,
            Map<String, Long> tableRowCounts,
            int activeConnections,
            int idleConnections,
            int totalConnections) {

        public boolean isSchemaReady() {
            return missingTables.isEmpty();
        }
    }
}
