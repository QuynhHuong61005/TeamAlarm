package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.UserPreferencesDao;
import com.mycompany.teamalarm.model.UserPreferences;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Nghiệp vụ đọc & lưu tùy chỉnh chuông báo thức, chế độ Không làm phiền (DND) và lọc thông báo.
 * Đồng bộ tức thì tới mọi tab/thiết bị đang mở qua WS USER_PREFERENCES_UPDATED.
 */
public class UserPreferenceService {

    private static final Pattern HHMM_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private final UserPreferencesDao preferencesDao;
    private final RealtimePublisher realtimePublisher;

    public UserPreferenceService(UserPreferencesDao preferencesDao, RealtimePublisher realtimePublisher) {
        this.preferencesDao = preferencesDao;
        this.realtimePublisher = realtimePublisher;
    }

    public UserPreferences getPreferences(Long userId) {
        if (userId == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập");
        }
        try {
            return preferencesDao.findByUserId(userId)
                    .orElseGet(() -> UserPreferences.defaultForUser(userId));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải cài đặt cá nhân", e);
        }
    }

    public UserPreferences updatePreferences(Long userId, UserPreferences input) {
        if (userId == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập");
        }
        if (input == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu dữ liệu cài đặt");
        }

        String sound = (input.getAlarmSound() == null || input.getAlarmSound().isBlank())
                ? "CHIME"
                : input.getAlarmSound().trim().toUpperCase(Locale.ROOT);
        if (!UserPreferences.ALLOWED_SOUNDS.contains(sound)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Kiểu nhạc chuông không hợp lệ: " + sound);
        }
        if (input.getAlarmVolume() < 0 || input.getAlarmVolume() > 100) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Âm lượng phải nằm trong khoảng 0–100%");
        }

        String start = (input.getDndStartTime() == null) ? "22:00" : input.getDndStartTime().trim();
        String end = (input.getDndEndTime() == null) ? "07:00" : input.getDndEndTime().trim();
        if (!HHMM_PATTERN.matcher(start).matches() || !HHMM_PATTERN.matcher(end).matches()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khung giờ Không làm phiền phải theo định dạng HH:mm");
        }

        String tz = (input.getDndTimezone() == null || input.getDndTimezone().isBlank())
                ? "Asia/Ho_Chi_Minh"
                : input.getDndTimezone().trim();
        try {
            ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Múi giờ không hợp lệ: " + tz);
        }

        UserPreferences toSave = new UserPreferences();
        toSave.setUserId(userId);
        toSave.setAlarmSound(sound);
        toSave.setAlarmVolume(input.getAlarmVolume());
        toSave.setAlarmRepeat(input.isAlarmRepeat());
        toSave.setDndEnabled(input.isDndEnabled());
        toSave.setDndStartTime(start);
        toSave.setDndEndTime(end);
        toSave.setDndTimezone(tz);
        toSave.setDndAllowUrgentPing(input.isDndAllowUrgentPing());
        toSave.setNotifyGroupInvite(input.isNotifyGroupInvite());
        toSave.setNotifyPoll(input.isNotifyPoll());
        toSave.setNotifyTask(input.isNotifyTask());
        toSave.setNotifyEventAlarm(input.isNotifyEventAlarm());

        try {
            UserPreferences saved = preferencesDao.upsert(toSave);
            if (realtimePublisher != null) {
                realtimePublisher.onUserPreferencesUpdated(userId, saved);
            }
            return saved;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi lưu cài đặt cá nhân", e);
        }
    }
}
