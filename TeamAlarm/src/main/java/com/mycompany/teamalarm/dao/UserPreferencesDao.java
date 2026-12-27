package com.mycompany.teamalarm.dao;

import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.db.JdbcUtil;
import com.mycompany.teamalarm.model.UserPreferences;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * DAO truy cập bảng user_preferences (cài đặt chuông báo thức, DND & lọc thông báo).
 */
public class UserPreferencesDao {

    private final DatabaseManager db;

    public UserPreferencesDao() {
        this(DatabaseManager.getInstance());
    }

    public UserPreferencesDao(DatabaseManager db) {
        this.db = db;
    }

    public Optional<UserPreferences> findByUserId(long userId) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return findByUserId(conn, userId);
        }
    }

    public Optional<UserPreferences> findByUserId(Connection conn, long userId) throws SQLException {
        String sql = "SELECT * FROM user_preferences WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public UserPreferences upsert(UserPreferences prefs) throws SQLException {
        try (Connection conn = db.getConnection()) {
            return upsert(conn, prefs);
        }
    }

    public UserPreferences upsert(Connection conn, UserPreferences prefs) throws SQLException {
        String sql = """
                INSERT INTO user_preferences (
                    user_id, alarm_sound, alarm_volume, alarm_repeat,
                    dnd_enabled, dnd_start_time, dnd_end_time, dnd_timezone, dnd_allow_urgent_ping,
                    notify_group_invite, notify_poll, notify_task, notify_event_alarm
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET
                    alarm_sound           = EXCLUDED.alarm_sound,
                    alarm_volume          = EXCLUDED.alarm_volume,
                    alarm_repeat          = EXCLUDED.alarm_repeat,
                    dnd_enabled           = EXCLUDED.dnd_enabled,
                    dnd_start_time        = EXCLUDED.dnd_start_time,
                    dnd_end_time          = EXCLUDED.dnd_end_time,
                    dnd_timezone          = EXCLUDED.dnd_timezone,
                    dnd_allow_urgent_ping = EXCLUDED.dnd_allow_urgent_ping,
                    notify_group_invite   = EXCLUDED.notify_group_invite,
                    notify_poll           = EXCLUDED.notify_poll,
                    notify_task           = EXCLUDED.notify_task,
                    notify_event_alarm    = EXCLUDED.notify_event_alarm,
                    updated_at            = NOW()
                RETURNING *
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, prefs.getUserId());
            ps.setString(2, prefs.getAlarmSound());
            ps.setInt(3, prefs.getAlarmVolume());
            ps.setBoolean(4, prefs.isAlarmRepeat());
            ps.setBoolean(5, prefs.isDndEnabled());
            ps.setString(6, prefs.getDndStartTime());
            ps.setString(7, prefs.getDndEndTime());
            ps.setString(8, prefs.getDndTimezone());
            ps.setBoolean(9, prefs.isDndAllowUrgentPing());
            ps.setBoolean(10, prefs.isNotifyGroupInvite());
            ps.setBoolean(11, prefs.isNotifyPoll());
            ps.setBoolean(12, prefs.isNotifyTask());
            ps.setBoolean(13, prefs.isNotifyEventAlarm());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    private static UserPreferences mapRow(ResultSet rs) throws SQLException {
        UserPreferences p = new UserPreferences();
        p.setUserId(rs.getLong("user_id"));
        p.setAlarmSound(rs.getString("alarm_sound"));
        p.setAlarmVolume(rs.getInt("alarm_volume"));
        p.setAlarmRepeat(rs.getBoolean("alarm_repeat"));
        p.setDndEnabled(rs.getBoolean("dnd_enabled"));
        p.setDndStartTime(rs.getString("dnd_start_time"));
        p.setDndEndTime(rs.getString("dnd_end_time"));
        p.setDndTimezone(rs.getString("dnd_timezone"));
        p.setDndAllowUrgentPing(rs.getBoolean("dnd_allow_urgent_ping"));
        p.setNotifyGroupInvite(rs.getBoolean("notify_group_invite"));
        p.setNotifyPoll(rs.getBoolean("notify_poll"));
        p.setNotifyTask(rs.getBoolean("notify_task"));
        p.setNotifyEventAlarm(rs.getBoolean("notify_event_alarm"));
        p.setUpdatedAt(JdbcUtil.getOffsetDateTime(rs, "updated_at"));
        return p;
    }
}
