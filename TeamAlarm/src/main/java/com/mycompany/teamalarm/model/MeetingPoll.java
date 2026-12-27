package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Thực thể ánh xạ bảng meeting_polls kèm danh sách khung giờ ứng viên và thống kê bình chọn.
 */
public class MeetingPoll {

    private Long id;
    private Long groupId;
    private String groupName;
    private Long createdBy;
    private String creatorUsername;
    private String creatorFullName;
    private String title;
    private String description;
    private String location;
    private String meetingUrl;
    private String color = "#2563EB";
    private int durationMinutes = 60;
    private OffsetDateTime deadlineAt;
    private PollStatus status = PollStatus.OPEN;
    private Long finalizedOptionId;
    private Long finalizedEventId;
    private Long finalizedBy;
    private String finalizedByFullName;
    private OffsetDateTime finalizedAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    private int totalMembers;
    private int voterCount;
    private boolean currentUserVoted;
    private List<MeetingPollOption> options = new ArrayList<>();

    public MeetingPoll() {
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

    public int getDurationMinutes() {
        return durationMinutes;
    }

    public void setDurationMinutes(int durationMinutes) {
        this.durationMinutes = durationMinutes;
    }

    public OffsetDateTime getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(OffsetDateTime deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public PollStatus getStatus() {
        return status;
    }

    public void setStatus(PollStatus status) {
        this.status = status;
    }

    public Long getFinalizedOptionId() {
        return finalizedOptionId;
    }

    public void setFinalizedOptionId(Long finalizedOptionId) {
        this.finalizedOptionId = finalizedOptionId;
    }

    public Long getFinalizedEventId() {
        return finalizedEventId;
    }

    public void setFinalizedEventId(Long finalizedEventId) {
        this.finalizedEventId = finalizedEventId;
    }

    public Long getFinalizedBy() {
        return finalizedBy;
    }

    public void setFinalizedBy(Long finalizedBy) {
        this.finalizedBy = finalizedBy;
    }

    public String getFinalizedByFullName() {
        return finalizedByFullName;
    }

    public void setFinalizedByFullName(String finalizedByFullName) {
        this.finalizedByFullName = finalizedByFullName;
    }

    public OffsetDateTime getFinalizedAt() {
        return finalizedAt;
    }

    public void setFinalizedAt(OffsetDateTime finalizedAt) {
        this.finalizedAt = finalizedAt;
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

    public int getTotalMembers() {
        return totalMembers;
    }

    public void setTotalMembers(int totalMembers) {
        this.totalMembers = totalMembers;
    }

    public int getVoterCount() {
        return voterCount;
    }

    public void setVoterCount(int voterCount) {
        this.voterCount = voterCount;
    }

    public boolean isCurrentUserVoted() {
        return currentUserVoted;
    }

    public void setCurrentUserVoted(boolean currentUserVoted) {
        this.currentUserVoted = currentUserVoted;
    }

    public List<MeetingPollOption> getOptions() {
        return options;
    }

    public void setOptions(List<MeetingPollOption> options) {
        this.options = (options != null) ? options : new ArrayList<>();
    }
}
