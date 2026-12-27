package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Thực thể ánh xạ bảng meeting_poll_options kèm tổng hợp số phiếu và danh sách phiếu công khai.
 */
public class MeetingPollOption {

    private Long id;
    private Long pollId;
    private OffsetDateTime startTime;
    private OffsetDateTime endTime;
    private OffsetDateTime createdAt;

    private int yesCount;
    private int ifNeededCount;
    private int noCount;
    private List<MeetingPollVote> votes = new ArrayList<>();

    public MeetingPollOption() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPollId() {
        return pollId;
    }

    public void setPollId(Long pollId) {
        this.pollId = pollId;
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

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public int getYesCount() {
        return yesCount;
    }

    public void setYesCount(int yesCount) {
        this.yesCount = yesCount;
    }

    public int getIfNeededCount() {
        return ifNeededCount;
    }

    public void setIfNeededCount(int ifNeededCount) {
        this.ifNeededCount = ifNeededCount;
    }

    public int getNoCount() {
        return noCount;
    }

    public void setNoCount(int noCount) {
        this.noCount = noCount;
    }

    public List<MeetingPollVote> getVotes() {
        return votes;
    }

    public void setVotes(List<MeetingPollVote> votes) {
        this.votes = (votes != null) ? votes : new ArrayList<>();
    }
}
