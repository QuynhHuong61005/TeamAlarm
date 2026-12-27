package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

public class TaskReminder {

    private Long id;
    private Long taskId;
    private int remindBeforeMinutes;
    private OffsetDateTime remindAt;
    private ReminderChannel channel = ReminderChannel.WEBSOCKET;
    private ReminderStatus status = ReminderStatus.PENDING;
    private OffsetDateTime sentAt;

    // Thuộc tính JOIN phục vụ Scheduler gửi thông báo/email
    private String taskTitle;
    private String taskDescription;
    private TaskPriority taskPriority;
    private OffsetDateTime taskDueAt;
    private Long groupId;
    private String groupName;
    private Long createdBy;
    private Long assigneeId;

    public TaskReminder() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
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

    public String getTaskTitle() {
        return taskTitle;
    }

    public void setTaskTitle(String taskTitle) {
        this.taskTitle = taskTitle;
    }

    public String getTaskDescription() {
        return taskDescription;
    }

    public void setTaskDescription(String taskDescription) {
        this.taskDescription = taskDescription;
    }

    public TaskPriority getTaskPriority() {
        return taskPriority;
    }

    public void setTaskPriority(TaskPriority taskPriority) {
        this.taskPriority = taskPriority;
    }

    public OffsetDateTime getTaskDueAt() {
        return taskDueAt;
    }

    public void setTaskDueAt(OffsetDateTime taskDueAt) {
        this.taskDueAt = taskDueAt;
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
}
