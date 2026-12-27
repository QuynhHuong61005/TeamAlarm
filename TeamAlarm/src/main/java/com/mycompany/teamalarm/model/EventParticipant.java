package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng event_participants (kèm thông tin user từ SELECT JOIN).
 */
public class EventParticipant {

    private Long eventId;
    private Long userId;
    private RsvpStatus rsvpStatus = RsvpStatus.PENDING;
    private OffsetDateTime respondedAt;

    // Thuộc tính JOIN từ users
    private String username;
    private String fullName;
    private String email;
    private String avatarUrl;

    public EventParticipant() {
    }

    public EventParticipant(Long eventId, Long userId, RsvpStatus rsvpStatus) {
        this.eventId = eventId;
        this.userId = userId;
        this.rsvpStatus = rsvpStatus;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public RsvpStatus getRsvpStatus() {
        return rsvpStatus;
    }

    public void setRsvpStatus(RsvpStatus rsvpStatus) {
        this.rsvpStatus = rsvpStatus;
    }

    public OffsetDateTime getRespondedAt() {
        return respondedAt;
    }

    public void setRespondedAt(OffsetDateTime respondedAt) {
        this.respondedAt = respondedAt;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }
}
