package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Thực thể ánh xạ bảng events.
 * - groupId == null => Lịch cá nhân (isPersonal() == true)
 * - groupId != null => Lịch nhóm
 * - version phục vụ Optimistic Locking và đồng bộ delta qua WebSocket.
 */
public class Event {

    private Long id;
    private Long groupId;
    private Long createdBy;
    private String title;
    private String description;
    private String location;
    private String meetingUrl;
    private String color = "#3B82F6";
    private OffsetDateTime startTime;
    private OffsetDateTime endTime;
    private EventStatus status = EventStatus.SCHEDULED;
    private String recurrenceRule;
    private OffsetDateTime recurrenceUntil;
    private String recurrenceTimezone;
    private Long parentEventId;
    private OffsetDateTime recurrenceInstanceStart;
    private Long version = 1L;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    // Thuộc tính tính toán / JSON trả về frontend cho sự kiện lặp
    private Long seriesMasterId;
    private String occurrenceKey;
    private boolean recurring;
    private boolean virtualOccurrence;

    // Thuộc tính JOIN hiển thị / mở rộng cho chi tiết sự kiện
    private String groupName;
    private String creatorUsername;
    private String creatorFullName;
    private RsvpStatus currentUserRsvp;
    private List<EventParticipant> participants;
    private List<EventReminder> reminders;

    // Thuộc tính JOIN nếu Event này là khung Time-block của một Task
    private Long linkedTaskId;
    private String linkedTaskTitle;
    private TaskStatus linkedTaskStatus;

    public Event() {
    }

    public boolean isPersonal() {
        return groupId == null;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getGroupId() {
        return groupId;
    }

    public void setGroupId(Long groupId) {
        this.groupId = groupId;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getMeetingUrl() {
        return meetingUrl;
    }

    public void setMeetingUrl(String meetingUrl) {
        this.meetingUrl = meetingUrl;
    }

    public String getColor() {
        return color;
    }

    public void setColor(String color) {
        this.color = color;
    }

    public OffsetDateTime getStartTime() {
        return startTime;
    }

    public void setStartTime(OffsetDateTime startTime) {
        this.startTime = startTime;
    }

    public OffsetDateTime getEndTime() {
        return endTime;
    }

    public void setEndTime(OffsetDateTime endTime) {
        this.endTime = endTime;
    }

    public EventStatus getStatus() {
        return status;
    }

    public void setStatus(EventStatus status) {
        this.status = status;
    }

    public Event copyForOccurrence(OffsetDateTime occStart, OffsetDateTime occEnd) {
        Event copy = new Event();
        copy.setId(this.id);
        copy.setGroupId(this.groupId);
        copy.setCreatedBy(this.createdBy);
        copy.setTitle(this.title);
        copy.setDescription(this.description);
        copy.setLocation(this.location);
        copy.setMeetingUrl(this.meetingUrl);
        copy.setColor(this.color);
        copy.setStartTime(occStart);
        copy.setEndTime(occEnd);
        copy.setStatus(this.status);
        copy.setRecurrenceRule(this.recurrenceRule);
        copy.setRecurrenceUntil(this.recurrenceUntil);
        copy.setRecurrenceTimezone(this.recurrenceTimezone);
        copy.setParentEventId(this.parentEventId);
        copy.setRecurrenceInstanceStart(occStart);
        copy.setVersion(this.version);
        copy.setCreatedAt(this.createdAt);
        copy.setUpdatedAt(this.updatedAt);
        copy.setGroupName(this.groupName);
        copy.setCreatorUsername(this.creatorUsername);
        copy.setCreatorFullName(this.creatorFullName);
        copy.setCurrentUserRsvp(this.currentUserRsvp);
        copy.setParticipants(this.participants);
        copy.setReminders(this.reminders);
        copy.setSeriesMasterId(this.id);
        copy.setOccurrenceKey(this.id + ":" + occStart.toInstant().toEpochMilli());
        copy.setRecurring(true);
        copy.setVirtualOccurrence(true);
        return copy;
    }

    public String getRecurrenceRule() {
        return recurrenceRule;
    }

    public void setRecurrenceRule(String recurrenceRule) {
        this.recurrenceRule = recurrenceRule;
    }

    public OffsetDateTime getRecurrenceUntil() {
        return recurrenceUntil;
    }

    public void setRecurrenceUntil(OffsetDateTime recurrenceUntil) {
        this.recurrenceUntil = recurrenceUntil;
    }

    public String getRecurrenceTimezone() {
        return recurrenceTimezone;
    }

    public void setRecurrenceTimezone(String recurrenceTimezone) {
        this.recurrenceTimezone = recurrenceTimezone;
    }

    public Long getParentEventId() {
        return parentEventId;
    }

    public void setParentEventId(Long parentEventId) {
        this.parentEventId = parentEventId;
    }

    public OffsetDateTime getRecurrenceInstanceStart() {
        return recurrenceInstanceStart;
    }

    public void setRecurrenceInstanceStart(OffsetDateTime recurrenceInstanceStart) {
        this.recurrenceInstanceStart = recurrenceInstanceStart;
    }

    public Long getSeriesMasterId() {
        return seriesMasterId;
    }

    public void setSeriesMasterId(Long seriesMasterId) {
        this.seriesMasterId = seriesMasterId;
    }

    public String getOccurrenceKey() {
        return occurrenceKey;
    }

    public void setOccurrenceKey(String occurrenceKey) {
        this.occurrenceKey = occurrenceKey;
    }

    public boolean isRecurring() {
        return recurring;
    }

    public void setRecurring(boolean recurring) {
        this.recurring = recurring;
    }

    public boolean isVirtualOccurrence() {
        return virtualOccurrence;
    }

    public void setVirtualOccurrence(boolean virtualOccurrence) {
        this.virtualOccurrence = virtualOccurrence;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getGroupName() {
        return groupName;
    }

    public void setGroupName(String groupName) {
        this.groupName = groupName;
    }

    public String getCreatorUsername() {
        return creatorUsername;
    }

    public void setCreatorUsername(String creatorUsername) {
        this.creatorUsername = creatorUsername;
    }

    public String getCreatorFullName() {
        return creatorFullName;
    }

    public void setCreatorFullName(String creatorFullName) {
        this.creatorFullName = creatorFullName;
    }

    public RsvpStatus getCurrentUserRsvp() {
        return currentUserRsvp;
    }

    public void setCurrentUserRsvp(RsvpStatus currentUserRsvp) {
        this.currentUserRsvp = currentUserRsvp;
    }

    public List<EventParticipant> getParticipants() {
        return participants;
    }

    public void setParticipants(List<EventParticipant> participants) {
        this.participants = participants;
    }

    public List<EventReminder> getReminders() {
        return reminders;
    }

    public void setReminders(List<EventReminder> reminders) {
        this.reminders = reminders;
    }

    public Long getLinkedTaskId() {
        return linkedTaskId;
    }

    public void setLinkedTaskId(Long linkedTaskId) {
        this.linkedTaskId = linkedTaskId;
    }

    public String getLinkedTaskTitle() {
        return linkedTaskTitle;
    }

    public void setLinkedTaskTitle(String linkedTaskTitle) {
        this.linkedTaskTitle = linkedTaskTitle;
    }

    public TaskStatus getLinkedTaskStatus() {
        return linkedTaskStatus;
    }

    public void setLinkedTaskStatus(TaskStatus linkedTaskStatus) {
        this.linkedTaskStatus = linkedTaskStatus;
    }
}
