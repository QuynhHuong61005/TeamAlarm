package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng group_invitations (kèm tên nhóm, người mời, người được mời từ SELECT JOIN).
 */
public class GroupInvitation {

    private Long id;
    private Long groupId;
    private Long inviterId;
    private Long inviteeId;
    private GroupRoleCode intendedRole = GroupRoleCode.EDITOR;
    private InvitationStatus status = InvitationStatus.PENDING;
    private OffsetDateTime createdAt;
    private OffsetDateTime respondedAt;

    // Thuộc tính JOIN hiển thị
    private String groupName;
    private String inviterUsername;
    private String inviterFullName;
    private String inviteeUsername;
    private String inviteeFullName;

    public GroupInvitation() {
    }

    public GroupInvitation(Long groupId, Long inviterId, Long inviteeId, GroupRoleCode intendedRole) {
        this.groupId = groupId;
        this.inviterId = inviterId;
        this.inviteeId = inviteeId;
        this.intendedRole = intendedRole;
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

    public Long getInviterId() {
        return inviterId;
    }

    public void setInviterId(Long inviterId) {
        this.inviterId = inviterId;
    }

    public Long getInviteeId() {
        return inviteeId;
    }

    public void setInviteeId(Long inviteeId) {
        this.inviteeId = inviteeId;
    }

    public GroupRoleCode getIntendedRole() {
        return intendedRole;
    }

    public void setIntendedRole(GroupRoleCode intendedRole) {
        this.intendedRole = intendedRole;
    }

    public InvitationStatus getStatus() {
        return status;
    }

    public void setStatus(InvitationStatus status) {
        this.status = status;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getRespondedAt() {
        return respondedAt;
    }

    public void setRespondedAt(OffsetDateTime respondedAt) {
        this.respondedAt = respondedAt;
    }

    public String getGroupName() {
        return groupName;
    }

    public void setGroupName(String groupName) {
        this.groupName = groupName;
    }

    public String getInviterUsername() {
        return inviterUsername;
    }

    public void setInviterUsername(String inviterUsername) {
        this.inviterUsername = inviterUsername;
    }

    public String getInviterFullName() {
        return inviterFullName;
    }

    public void setInviterFullName(String inviterFullName) {
        this.inviterFullName = inviterFullName;
    }

    public String getInviteeUsername() {
        return inviteeUsername;
    }

    public void setInviteeUsername(String inviteeUsername) {
        this.inviteeUsername = inviteeUsername;
    }

    public String getInviteeFullName() {
        return inviteeFullName;
    }

    public void setInviteeFullName(String inviteeFullName) {
        this.inviteeFullName = inviteeFullName;
    }
}
