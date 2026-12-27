package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng alarm_firings: định danh một phiên nổ chuông thực tế
 * của một buổi sự kiện cụ thể (event_id, occurrence_start, remind_before_minutes).
 */
public class AlarmFiring {

    private Long id;
    private Long eventId;
    private Long reminderId;
    private OffsetDateTime occurrenceStart;
    private OffsetDateTime occurrenceEnd;
    private int remindBeforeMinutes;
    private AlarmFiringStatus status = AlarmFiringStatus.ACTIVE;
    private OffsetDateTime firedAt;

    // Thuộc tính JOIN từ events & groups
    private String eventTitle;
    private String eventDescription;
    private String eventLocation;
    private String eventMeetingUrl;
    private Long groupId;
    private String groupName;
    private Long eventCreatedBy;

    public AlarmFiring() {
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

    public Long getReminderId() {
        return reminderId;
    }

    public void setReminderId(Long reminderId) {
        this.reminderId = reminderId;
    }

    public OffsetDateTime getOccurrenceStart() {
        return occurrenceStart;
    }

    public void setOccurrenceStart(OffsetDateTime occurrenceStart) {
        this.occurrenceStart = occurrenceStart;
    }

    public OffsetDateTime getOccurrenceEnd() {
        return occurrenceEnd;
    }

    public void setOccurrenceEnd(OffsetDateTime occurrenceEnd) {
        this.occurrenceEnd = occurrenceEnd;
    }

    public int getRemindBeforeMinutes() {
        return remindBeforeMinutes;
    }

    public void setRemindBeforeMinutes(int remindBeforeMinutes) {
        this.remindBeforeMinutes = remindBeforeMinutes;
    }

    public AlarmFiringStatus getStatus() {
        return status;
    }

    public void setStatus(AlarmFiringStatus status) {
        this.status = status;
    }

    public OffsetDateTime getFiredAt() {
        return firedAt;
    }

    public void setFiredAt(OffsetDateTime firedAt) {
        this.firedAt = firedAt;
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

    public Long getEventCreatedBy() {
        return eventCreatedBy;
    }

    public void setEventCreatedBy(Long eventCreatedBy) {
        this.eventCreatedBy = eventCreatedBy;
    }
}
