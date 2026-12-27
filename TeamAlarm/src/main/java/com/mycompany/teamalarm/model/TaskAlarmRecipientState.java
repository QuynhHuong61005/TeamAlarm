package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

public class TaskAlarmRecipientState {

    private Long firingId;
    private Long userId;
    private AlarmRecipientStateCode state = AlarmRecipientStateCode.PENDING;
    private OffsetDateTime snoozeUntil;
    private Integer snoozeMinutes;
    private int snoozeCount;
    private OffsetDateTime ackedAt;
    private OffsetDateTime lastPingedAt;
    private Long lastPingedBy;
    private int pingCount;
    private OffsetDateTime updatedAt;

    public TaskAlarmRecipientState() {
    }

    public Long getFiringId() {
        return firingId;
    }

    public void setFiringId(Long firingId) {
        this.firingId = firingId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public AlarmRecipientStateCode getState() {
        return state;
    }

    public void setState(AlarmRecipientStateCode state) {
        this.state = state;
    }

    public OffsetDateTime getSnoozeUntil() {
        return snoozeUntil;
    }

    public void setSnoozeUntil(OffsetDateTime snoozeUntil) {
        this.snoozeUntil = snoozeUntil;
    }

    public Integer getSnoozeMinutes() {
        return snoozeMinutes;
    }

    public void setSnoozeMinutes(Integer snoozeMinutes) {
        this.snoozeMinutes = snoozeMinutes;
    }

    public int getSnoozeCount() {
        return snoozeCount;
    }

    public void setSnoozeCount(int snoozeCount) {
        this.snoozeCount = snoozeCount;
    }

    public OffsetDateTime getAckedAt() {
        return ackedAt;
    }

    public void setAckedAt(OffsetDateTime ackedAt) {
        this.ackedAt = ackedAt;
    }

    public OffsetDateTime getLastPingedAt() {
        return lastPingedAt;
    }

    public void setLastPingedAt(OffsetDateTime lastPingedAt) {
        this.lastPingedAt = lastPingedAt;
    }

    public Long getLastPingedBy() {
        return lastPingedBy;
    }

    public void setLastPingedBy(Long lastPingedBy) {
        this.lastPingedBy = lastPingedBy;
    }

    public int getPingCount() {
        return pingCount;
    }

    public void setPingCount(int pingCount) {
        this.pingCount = pingCount;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
