package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng event_reminders (kèm thông tin sự kiện/nhóm JOIN khi Scheduler quét nhắc nhở đến hạn).
 */
public class EventReminder {

    private Long id;
    private Long eventId;
    private int remindBeforeMinutes;
    private OffsetDateTime remindAt;
    private ReminderChannel channel = ReminderChannel.WEBSOCKET;
    private ReminderStatus status = ReminderStatus.PENDING;
    private OffsetDateTime sentAt;

    // Thuộc tính JOIN từ events & groups (phục vụ tạo nội dung thông báo / email)
    private String eventTitle;
    private String eventDescription;
    private String eventLocation;
    private String eventMeetingUrl;
    private OffsetDateTime eventStartTime;
    private OffsetDateTime eventEndTime;
    private Long groupId;
    private String groupName;
    // Thuộc tính phục vụ tự động dời lịch nhắc cho sự kiện lặp
    private transient String recurrenceRule;
    private transient String recurrenceTimezone;
    private transient OffsetDateTime recurrenceUntil;
    private transient OffsetDateTime seriesStartTime;
    private transient OffsetDateTime seriesEndTime;

    public EventReminder() {
    }

    public EventReminder(Long eventId, int remindBeforeMinutes, OffsetDateTime remindAt, ReminderChannel channel) {
        this.eventId = eventId;
        this.remindBeforeMinutes = remindBeforeMinutes;
        this.remindAt = remindAt;
        this.channel = channel;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public int getRemindBeforeMinutes() {
        return remindBeforeMinutes;
    }

    public void setRemindBeforeMinutes(int remindBeforeMinutes) {
        this.remindBeforeMinutes = remindBeforeMinutes;
    }

    public OffsetDateTime getRemindAt() {
        return remindAt;
    }

    public void setRemindAt(OffsetDateTime remindAt) {
        this.remindAt = remindAt;
    }

    public ReminderChannel getChannel() {
        return channel;
    }

    public void setChannel(ReminderChannel channel) {
        this.channel = channel;
    }

    public ReminderStatus getStatus() {
        return status;
    }

    public void setStatus(ReminderStatus status) {
        this.status = status;
    }

    public OffsetDateTime getSentAt() {
        return sentAt;
    }

    public void setSentAt(OffsetDateTime sentAt) {
        this.sentAt = sentAt;
    }

    public String getEventTitle() {
        return eventTitle;
    }

    public void setEventTitle(String eventTitle) {
        this.eventTitle = eventTitle;
    }

    public String getEventDescription() {
        return eventDescription;
    }

    public void setEventDescription(String eventDescription) {
        this.eventDescription = eventDescription;
    }

    public String getEventLocation() {
        return eventLocation;
    }

    public void setEventLocation(String eventLocation) {
        this.eventLocation = eventLocation;
    }

    public String getEventMeetingUrl() {
        return eventMeetingUrl;
    }

    public void setEventMeetingUrl(String eventMeetingUrl) {
        this.eventMeetingUrl = eventMeetingUrl;
    }

    public OffsetDateTime getEventStartTime() {
        return eventStartTime;
    }

    public void setEventStartTime(OffsetDateTime eventStartTime) {
        this.eventStartTime = eventStartTime;
    }

    public OffsetDateTime getEventEndTime() {
        return eventEndTime;
    }

    public void setEventEndTime(OffsetDateTime eventEndTime) {
        this.eventEndTime = eventEndTime;
    }

    public Long getGroupId() {
        return groupId;
    }

    public void setGroupId(Long groupId) {
        this.groupId = groupId;
    }

    public String getGroupName() {
        return groupName;
    }

    public void setGroupName(String groupName) {
        this.groupName = groupName;
    }

    public String getRecurrenceRule() {
        return recurrenceRule;
    }

    public void setRecurrenceRule(String recurrenceRule) {
        this.recurrenceRule = recurrenceRule;
    }

    public String getRecurrenceTimezone() {
        return recurrenceTimezone;
    }

    public void setRecurrenceTimezone(String recurrenceTimezone) {
        this.recurrenceTimezone = recurrenceTimezone;
    }

    public OffsetDateTime getRecurrenceUntil() {
        return recurrenceUntil;
    }

    public void setRecurrenceUntil(OffsetDateTime recurrenceUntil) {
        this.recurrenceUntil = recurrenceUntil;
    }

    public OffsetDateTime getSeriesStartTime() {
        return seriesStartTime;
    }

    public void setSeriesStartTime(OffsetDateTime seriesStartTime) {
        this.seriesStartTime = seriesStartTime;
    }

    public OffsetDateTime getSeriesEndTime() {
        return seriesEndTime;
    }

    public void setSeriesEndTime(OffsetDateTime seriesEndTime) {
        this.seriesEndTime = seriesEndTime;
    }
}
