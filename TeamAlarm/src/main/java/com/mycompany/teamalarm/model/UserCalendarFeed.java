package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Cấu hình Secret iCal Feed URL để đồng bộ lịch sang Google Calendar / Apple Calendar.
 */
public class UserCalendarFeed {

    private Long userId;
    private String feedToken;
    private boolean enabled;
    private boolean includePersonal;
    private boolean includeGroups;
    private OffsetDateTime rotatedAt;
    private OffsetDateTime updatedAt;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getFeedToken() {
        return feedToken;
    }

    public void setFeedToken(String feedToken) {
        this.feedToken = feedToken;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isIncludePersonal() {
        return includePersonal;
    }

    public void setIncludePersonal(boolean includePersonal) {
        this.includePersonal = includePersonal;
    }

    public boolean isIncludeGroups() {
        return includeGroups;
    }

    public void setIncludeGroups(boolean includeGroups) {
        this.includeGroups = includeGroups;
    }

    public OffsetDateTime getRotatedAt() {
        return rotatedAt;
    }

    public void setRotatedAt(OffsetDateTime rotatedAt) {
        this.rotatedAt = rotatedAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
