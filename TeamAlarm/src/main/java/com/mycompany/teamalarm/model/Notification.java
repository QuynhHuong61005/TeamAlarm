package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng notifications.
 * Tách riêng isDelivered (đã đẩy qua WebSocket) và isRead (người dùng đã mở đọc).
 */
public class Notification {

    private Long id;
    private Long userId;
    private Long eventId;
    private Long reminderId;
    private Long taskId;
    private NotificationType type = NotificationType.REMINDER;
    private String title;
    private String message;
    private boolean delivered;
    private boolean read;
    private OffsetDateTime createdAt;

    public Notification() {
    }

    public Notification(Long userId, Long eventId, Long reminderId, NotificationType type, String title, String message) {
        this(userId, eventId, reminderId, null, type, title, message);
    }

    public Notification(Long userId, Long eventId, Long reminderId, Long taskId, NotificationType type, String title, String message) {
        this.userId = userId;
        this.eventId = eventId;
        this.reminderId = reminderId;
        this.taskId = taskId;
        this.type = type;
        this.title = title;
        this.message = message;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public Long getReminderId() {
        return reminderId;
    }

    public void setReminderId(Long reminderId) {
        this.reminderId = reminderId;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public NotificationType getType() {
        return type;
    }

    public void setType(NotificationType type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public boolean isDelivered() {
        return delivered;
    }

    public void setDelivered(boolean delivered) {
        this.delivered = delivered;
    }

    public boolean isRead() {
        return read;
    }

    public void setRead(boolean read) {
        this.read = read;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
