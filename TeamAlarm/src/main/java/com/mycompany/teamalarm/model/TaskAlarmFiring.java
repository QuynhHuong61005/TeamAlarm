package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

public class TaskAlarmFiring {

    private Long id;
    private Long taskId;
    private Long taskReminderId;
    private TaskAlarmTriggerKind triggerKind = TaskAlarmTriggerKind.REMINDER;
    private OffsetDateTime dueAtSnapshot;
    private int remindBeforeMinutes;
    private AlarmFiringStatus status = AlarmFiringStatus.ACTIVE;
    private OffsetDateTime firedAt;

    // Thuộc tính JOIN phục vụ đẩy báo thức & hiển thị
    private String taskTitle;
    private String taskDescription;
    private TaskPriority taskPriority;
    private TaskStatus taskStatus;
    private OffsetDateTime taskDueAt;
    private Long groupId;
    private String groupName;
    private Long createdBy;
    private Long assigneeId;
    private String assigneeFullName;

    public TaskAlarmFiring() {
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

    public Long getTaskReminderId() {
        return taskReminderId;
    }

    public void setTaskReminderId(Long taskReminderId) {
        this.taskReminderId = taskReminderId;
    }

    public TaskAlarmTriggerKind getTriggerKind() {
        return triggerKind;
    }

    public void setTriggerKind(TaskAlarmTriggerKind triggerKind) {
        this.triggerKind = triggerKind;
    }

    public OffsetDateTime getDueAtSnapshot() {
        return dueAtSnapshot;
    }

    public void setDueAtSnapshot(OffsetDateTime dueAtSnapshot) {
        this.dueAtSnapshot = dueAtSnapshot;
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

    public TaskStatus getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(TaskStatus taskStatus) {
        this.taskStatus = taskStatus;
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

    public String getAssigneeFullName() {
        return assigneeFullName;
    }

    public void setAssigneeFullName(String assigneeFullName) {
        this.assigneeFullName = assigneeFullName;
    }
}
