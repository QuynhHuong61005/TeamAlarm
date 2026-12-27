package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Thực thể ánh xạ bảng tasks (công việc cá nhân/nhóm, Action Item gắn sự kiện, Time-blocking).
 */
public class Task {

    public record LinkedEventSummary(
            Long id,
            String title,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            Long groupId,
            EventStatus status,
            Long createdBy) {
    }

    private Long id;
    private Long groupId;
    private Long eventId;
    private Long scheduledEventId;
    private Long createdBy;
    private Long assigneeId;
    private String title;
    private String description;
    private TaskPriority priority = TaskPriority.MEDIUM;
    private TaskStatus status = TaskStatus.TODO;
    private OffsetDateTime dueAt;
    private OffsetDateTime completedAt;
    private Long completedBy;
    private OffsetDateTime overdueNotifiedAt;
    private Long version = 1L;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    // Thuộc tính JOIN / tính toán trả về frontend
    private String groupName;
    private String creatorUsername;
    private String creatorFullName;
    private String assigneeUsername;
    private String assigneeFullName;
    private String assigneeAvatarUrl;
    private int checklistTotal;
    private int checklistCompleted;
    private boolean overdue;
    private boolean hasPrivateTimeblock;
    private OffsetDateTime lastPingedAt;
    private Long activeAlarmFiringId;
    private LinkedEventSummary linkedEvent;
    private LinkedEventSummary scheduledEvent;
    private List<TaskChecklistItem> checklistItems;
    private List<TaskReminder> reminders;

    public Task() {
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

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public Long getScheduledEventId() {
        return scheduledEventId;
    }

    public void setScheduledEventId(Long scheduledEventId) {
        this.scheduledEventId = scheduledEventId;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public Long getAssigneeId() {
        return assigneeId;
    }

    public void setAssigneeId(Long assigneeId) {
        this.assigneeId = assigneeId;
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

    public TaskPriority getPriority() {
        return priority;
    }

    public void setPriority(TaskPriority priority) {
        this.priority = priority;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public void setStatus(TaskStatus status) {
        this.status = status;
    }

    public OffsetDateTime getDueAt() {
        return dueAt;
    }

    public void setDueAt(OffsetDateTime dueAt) {
        this.dueAt = dueAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(OffsetDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public Long getCompletedBy() {
        return completedBy;
    }

    public void setCompletedBy(Long completedBy) {
        this.completedBy = completedBy;
    }

    public OffsetDateTime getOverdueNotifiedAt() {
        return overdueNotifiedAt;
    }

    public void setOverdueNotifiedAt(OffsetDateTime overdueNotifiedAt) {
        this.overdueNotifiedAt = overdueNotifiedAt;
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

    public String getAssigneeUsername() {
        return assigneeUsername;
    }

    public void setAssigneeUsername(String assigneeUsername) {
        this.assigneeUsername = assigneeUsername;
    }

    public String getAssigneeFullName() {
        return assigneeFullName;
    }

    public void setAssigneeFullName(String assigneeFullName) {
        this.assigneeFullName = assigneeFullName;
    }

    public String getAssigneeAvatarUrl() {
        return assigneeAvatarUrl;
    }

    public void setAssigneeAvatarUrl(String assigneeAvatarUrl) {
        this.assigneeAvatarUrl = assigneeAvatarUrl;
    }

    public int getChecklistTotal() {
        return checklistTotal;
    }

    public void setChecklistTotal(int checklistTotal) {
        this.checklistTotal = checklistTotal;
    }

    public int getChecklistCompleted() {
        return checklistCompleted;
    }

    public void setChecklistCompleted(int checklistCompleted) {
        this.checklistCompleted = checklistCompleted;
    }

    public boolean isOverdue() {
        return overdue;
    }

    public void setOverdue(boolean overdue) {
        this.overdue = overdue;
    }

    public boolean isHasPrivateTimeblock() {
        return hasPrivateTimeblock;
    }

    public void setHasPrivateTimeblock(boolean hasPrivateTimeblock) {
        this.hasPrivateTimeblock = hasPrivateTimeblock;
    }

    public OffsetDateTime getLastPingedAt() {
        return lastPingedAt;
    }

    public void setLastPingedAt(OffsetDateTime lastPingedAt) {
        this.lastPingedAt = lastPingedAt;
    }

    public Long getActiveAlarmFiringId() {
        return activeAlarmFiringId;
    }

    public void setActiveAlarmFiringId(Long activeAlarmFiringId) {
        this.activeAlarmFiringId = activeAlarmFiringId;
    }

    public LinkedEventSummary getLinkedEvent() {
        return linkedEvent;
    }

    public void setLinkedEvent(LinkedEventSummary linkedEvent) {
        this.linkedEvent = linkedEvent;
    }

    public LinkedEventSummary getScheduledEvent() {
        return scheduledEvent;
    }

    public void setScheduledEvent(LinkedEventSummary scheduledEvent) {
        this.scheduledEvent = scheduledEvent;
    }

    public List<TaskChecklistItem> getChecklistItems() {
        return checklistItems;
    }

    public void setChecklistItems(List<TaskChecklistItem> checklistItems) {
        this.checklistItems = checklistItems;
    }

    public List<TaskReminder> getReminders() {
        return reminders;
    }

    public void setReminders(List<TaskReminder> reminders) {
        this.reminders = reminders;
    }
}
