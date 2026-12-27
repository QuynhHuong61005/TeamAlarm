package com.mycompany.teamalarm.db;

import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.User;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseUpgradeIntegrationTest {

    private static DatabaseManager db;

    @BeforeAll
    static void setUp() {
        db = DatabaseManager.getInstance();
    }

    @Test
    void resetWithDemoSeedCreatesAll24TablesAndSampleData() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        DatabaseManager.HealthCheckResult health = db.checkHealth();
        assertTrue(health.isSchemaReady(), "Missing tables: " + health.missingTables());
        assertEquals(24, DatabaseManager.REQUIRED_TABLES.size());

        try (var conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM meeting_polls WHERE status = 'OPEN'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertTrue(rs.getInt(1) >= 1, "seed.sql must create at least 1 OPEN demo poll");
        }
        try (var conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM tasks");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertTrue(rs.getInt(1) >= 5, "seed.sql must create demo tasks");
        }
    }

    @Test
    void upgradesLegacy9TableSchemaWithoutLosingUsersOrFailingNewNotificationTypes() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        // Simulate legacy 9-table DB by dropping the 5 new tables and reverting chk_notifications_type
        db.inTransaction(conn -> {
            String[] legacySql = {
                "DROP TABLE IF EXISTS meeting_poll_votes CASCADE",
                "DROP TABLE IF EXISTS meeting_poll_options CASCADE",
                "DROP TABLE IF EXISTS meeting_polls CASCADE",
                "DROP TABLE IF EXISTS alarm_recipient_states CASCADE",
                "DROP TABLE IF EXISTS alarm_firings CASCADE",
                "ALTER TABLE notifications DROP CONSTRAINT IF EXISTS chk_notifications_type",
                """
                ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type CHECK (
                    type IN ('REMINDER', 'EVENT_CREATED', 'EVENT_UPDATED', 'EVENT_CANCELLED', 'GROUP_INVITE', 'ROLE_CHANGED', 'SYSTEM')
                )
                """
            };
            for (String sql : legacySql) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.execute();
                }
            }
            return null;
        });

        // Re-run non-destructive initialize
        DatabaseInitializer.initialize(db, false, false);
        assertTrue(db.checkHealth().isSchemaReady());

        User alice = new UserDao(db).findByUsername("alice").orElseThrow();
        NotificationDao notificationDao = new NotificationDao(db);
        for (NotificationType type : new NotificationType[]{
                NotificationType.ALARM_PING,
                NotificationType.POLL_CREATED,
                NotificationType.POLL_CLOSED,
                NotificationType.POLL_FINALIZED,
                NotificationType.TASK_ASSIGNED,
                NotificationType.TASK_UPDATED,
                NotificationType.TASK_COMPLETED,
                NotificationType.TASK_REMINDER,
                NotificationType.TASK_OVERDUE,
                NotificationType.TASK_PING,
                NotificationType.TASK_UNASSIGNED}) {
            Notification saved = notificationDao.insert(
                    new Notification(alice.getId(), null, null, null, type, "Test " + type, "Body"));
            assertNotNull(saved.getId());
        }
    }

    @Test
    void upgradesLegacy14TableSchemaWithoutLosingUsersOrEvents() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        db.inTransaction(conn -> {
            String[] legacySql = {
                "DROP TABLE IF EXISTS task_alarm_recipient_states CASCADE",
                "DROP TABLE IF EXISTS task_alarm_firings CASCADE",
                "DROP TABLE IF EXISTS task_reminders CASCADE",
                "DROP TABLE IF EXISTS task_checklist_items CASCADE",
                "DROP TABLE IF EXISTS tasks CASCADE",
                "ALTER TABLE notifications DROP COLUMN IF EXISTS task_id",
                "ALTER TABLE notifications DROP CONSTRAINT IF EXISTS chk_notifications_type",
                """
                ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type CHECK (
                    type IN (
                        'REMINDER', 'ALARM_PING',
                        'EVENT_CREATED', 'EVENT_UPDATED', 'EVENT_CANCELLED',
                        'GROUP_INVITE', 'ROLE_CHANGED',
                        'POLL_CREATED', 'POLL_CLOSED', 'POLL_FINALIZED',
                        'SYSTEM'
                    )
                )
                """
            };
            for (String sql : legacySql) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.execute();
                }
            }
            return null;
        });

        DatabaseInitializer.initialize(db, false, false);
        assertTrue(db.checkHealth().isSchemaReady());
        assertNotNull(new UserDao(db).findByUsername("alice").orElseThrow().getId());

        try (var conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT 1 FROM information_schema.columns WHERE table_name = 'notifications' AND column_name = 'task_id'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next(), "notifications.task_id column must be added on upgrade");
        }
    }

    @Test
    void upgradesLegacy19TableSchemaWithoutLosingUsersOrEvents() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        db.inTransaction(conn -> {
            String[] legacySql = {
                "DROP TRIGGER IF EXISTS trg_user_avatars_updated_at ON user_avatars",
                "DROP TABLE IF EXISTS user_avatars CASCADE",
                "DROP TABLE IF EXISTS password_reset_otps CASCADE"
            };
            for (String sql : legacySql) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.execute();
                }
            }
            return null;
        });

        DatabaseInitializer.initialize(db, false, false);
        assertTrue(db.checkHealth().isSchemaReady(), "Missing tables: " + db.checkHealth().missingTables());
        assertNotNull(new UserDao(db).findByUsername("alice").orElseThrow().getId());
    }

    @Test
    void upgradesLegacy21TableSchemaWithoutLosingUsersOrEvents() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        db.inTransaction(conn -> {
            String[] legacySql = {
                "DROP TRIGGER IF EXISTS trg_user_preferences_updated_at ON user_preferences",
                "DROP TRIGGER IF EXISTS trg_user_calendar_feeds_updated_at ON user_calendar_feeds",
                "DROP TABLE IF EXISTS user_preferences CASCADE",
                "DROP TABLE IF EXISTS user_calendar_feeds CASCADE",
                "DROP TABLE IF EXISTS group_invite_links CASCADE"
            };
            for (String sql : legacySql) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.execute();
                }
            }
            return null;
        });

        DatabaseInitializer.initialize(db, false, false);
        assertTrue(db.checkHealth().isSchemaReady(), "Missing tables: " + db.checkHealth().missingTables());
        assertNotNull(new UserDao(db).findByUsername("alice").orElseThrow().getId());
    }

    @Test
    void upgradesLegacy24TableSchemaMissingMeetingUrlColumns() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        db.inTransaction(conn -> {
            for (String sql : new String[]{
                "ALTER TABLE events DROP COLUMN IF EXISTS meeting_url",
                "ALTER TABLE meeting_polls DROP COLUMN IF EXISTS meeting_url"
            }) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.execute();
                }
            }
            return null;
        });

        DatabaseInitializer.initialize(db, false, false);
        try (var conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM information_schema.columns "
                             + "WHERE table_schema = 'public' AND column_name = 'meeting_url' "
                             + "AND table_name IN ('events', 'meeting_polls')");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(2, rs.getInt(1), "Both events and meeting_polls must have meeting_url after upgrade");
        }
        assertNotNull(new UserDao(db).findByUsername("alice").orElseThrow().getId());
    }
}
