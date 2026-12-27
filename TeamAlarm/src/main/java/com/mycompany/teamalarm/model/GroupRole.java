package com.mycompany.teamalarm.model;

/**
 * Thực thể ánh xạ bảng group_roles (danh mục 4 cấp phân quyền chuẩn 3NF).
 */
public class GroupRole {

    private GroupRoleCode code;
    private String name;
    private String description;
    private boolean canManageGroup;
    private boolean canManageMembers;
    private boolean canCreateEvent;
    private boolean canEditAnyEvent;

    public GroupRole() {
    }

    public GroupRoleCode getCode() {
        return code;
    }

    public void setCode(GroupRoleCode code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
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
