package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;
import java.util.Set;

/**
 * Tùy chỉnh chuông báo thức, chế độ Không làm phiền (DND) và lọc thông báo theo từng người dùng.
 */
public class UserPreferences {

    public static final Set<String> ALLOWED_SOUNDS = Set.of("CHIME", "GENTLE", "CLASSIC", "URGENT", "DIGITAL");

    private Long userId;
    private String alarmSound;
    private int alarmVolume;
    private boolean alarmRepeat;
    private boolean dndEnabled;
    private String dndStartTime;
    private String dndEndTime;
    private String dndTimezone;
    private boolean dndAllowUrgentPing;
    private boolean notifyGroupInvite;
    private boolean notifyPoll;
    private boolean notifyTask;
    private boolean notifyEventAlarm;
    private OffsetDateTime updatedAt;

    public static UserPreferences defaultForUser(Long userId) {
        UserPreferences p = new UserPreferences();
        p.setUserId(userId);
        p.setAlarmSound("CHIME");
        p.setAlarmVolume(80);
        p.setAlarmRepeat(true);
        p.setDndEnabled(false);
        p.setDndStartTime("22:00");
        p.setDndEndTime("07:00");
        p.setDndTimezone("Asia/Ho_Chi_Minh");
        p.setDndAllowUrgentPing(true);
        p.setNotifyGroupInvite(true);
        p.setNotifyPoll(true);
        p.setNotifyTask(true);
        p.setNotifyEventAlarm(true);
        return p;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getAlarmSound() {
        return alarmSound;
    }

    public void setAlarmSound(String alarmSound) {
        this.alarmSound = alarmSound;
    }

    public int getAlarmVolume() {
        return alarmVolume;
    }

    public void setAlarmVolume(int alarmVolume) {
        this.alarmVolume = alarmVolume;
    }

    public boolean isAlarmRepeat() {
        return alarmRepeat;
    }

    public void setAlarmRepeat(boolean alarmRepeat) {
        this.alarmRepeat = alarmRepeat;
    }

    public boolean isDndEnabled() {
        return dndEnabled;
    }

    public void setDndEnabled(boolean dndEnabled) {
        this.dndEnabled = dndEnabled;
    }

    public String getDndStartTime() {
        return dndStartTime;
    }

    public void setDndStartTime(String dndStartTime) {
        this.dndStartTime = dndStartTime;
    }

    public String getDndEndTime() {
        return dndEndTime;
    }

    public void setDndEndTime(String dndEndTime) {
        this.dndEndTime = dndEndTime;
    }

    public String getDndTimezone() {
        return dndTimezone;
    }

    public void setDndTimezone(String dndTimezone) {
        this.dndTimezone = dndTimezone;
    }

    public boolean isDndAllowUrgentPing() {
        return dndAllowUrgentPing;
    }

    public void setDndAllowUrgentPing(boolean dndAllowUrgentPing) {
        this.dndAllowUrgentPing = dndAllowUrgentPing;
    }

    public boolean isNotifyGroupInvite() {
        return notifyGroupInvite;
    }

    public void setNotifyGroupInvite(boolean notifyGroupInvite) {
        this.notifyGroupInvite = notifyGroupInvite;
    }

    public boolean isNotifyPoll() {
        return notifyPoll;
    }

    public void setNotifyPoll(boolean notifyPoll) {
        this.notifyPoll = notifyPoll;
    }

    public boolean isNotifyTask() {
        return notifyTask;
    }

    public void setNotifyTask(boolean notifyTask) {
        this.notifyTask = notifyTask;
    }

    public boolean isNotifyEventAlarm() {
        return notifyEventAlarm;
    }

    public void setNotifyEventAlarm(boolean notifyEventAlarm) {
        this.notifyEventAlarm = notifyEventAlarm;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
