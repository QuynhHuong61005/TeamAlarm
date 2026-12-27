package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Thực thể ánh xạ bảng group_members (kèm thông tin user và quyền JOIN từ group_roles).
 */
public class GroupMember {

    private Long groupId;
    private Long userId;
    private GroupRoleCode roleCode;
    private OffsetDateTime joinedAt;

    // Thuộc tính JOIN từ users & group_roles
    private String username;
    private String fullName;
    private String email;
    private String avatarUrl;
    private String roleName;
    private boolean canManageGroup;
    private boolean canManageMembers;
    private boolean canCreateEvent;
    private boolean canEditAnyEvent;

    public GroupMember() {
    }

    public Long getGroupId() {
        return groupId;
    }

    public void setGroupId(Long groupId) {
        this.groupId = groupId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public GroupRoleCode getRoleCode() {
        return roleCode;
    }

    public void setRoleCode(GroupRoleCode roleCode) {
        this.roleCode = roleCode;
    }

    public OffsetDateTime getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(OffsetDateTime joinedAt) {
        this.joinedAt = joinedAt;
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

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }

    public boolean isCanManageGroup() {
        return canManageGroup;
    }

    public void setCanManageGroup(boolean canManageGroup) {
        this.canManageGroup = canManageGroup;
    }

    public boolean isCanManageMembers() {
        return canManageMembers;
    }

    public void setCanManageMembers(boolean canManageMembers) {
        this.canManageMembers = canManageMembers;
    }

    public boolean isCanCreateEvent() {
        return canCreateEvent;
    }

    public void setCanCreateEvent(boolean canCreateEvent) {
        this.canCreateEvent = canCreateEvent;
    }

    public boolean isCanEditAnyEvent() {
        return canEditAnyEvent;
    }

    public void setCanEditAnyEvent(boolean canEditAnyEvent) {
        this.canEditAnyEvent = canEditAnyEvent;
    }
}
