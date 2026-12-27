package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng meeting_poll_votes kèm thông tin hiển thị người bầu.
 */
public class MeetingPollVote {

    private Long optionId;
    private Long userId;
    private PollVoteValue voteValue;
    private OffsetDateTime votedAt;

    // Thuộc tính JOIN từ users
    private String username;
    private String fullName;
    private String avatarUrl;

    public MeetingPollVote() {
    }

    public Long getOptionId() {
        return optionId;
    }

    public void setOptionId(Long optionId) {
        this.optionId = optionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public PollVoteValue getVoteValue() {
        return voteValue;
    }

    public void setVoteValue(PollVoteValue voteValue) {
        this.voteValue = voteValue;
    }

    public OffsetDateTime getVotedAt() {
        return votedAt;
    }

    public void setVotedAt(OffsetDateTime votedAt) {
        this.votedAt = votedAt;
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

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }
}
