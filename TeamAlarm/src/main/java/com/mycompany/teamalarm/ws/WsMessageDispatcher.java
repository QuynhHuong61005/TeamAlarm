package com.mycompany.teamalarm.ws;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.TaskReminderDao;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.InvitationStatus;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.PollStatus;
import com.mycompany.teamalarm.model.PollVoteValue;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.recurrence.RecurrenceEditScope;
import com.mycompany.teamalarm.security.AuthRateLimiter;
import com.mycompany.teamalarm.service.AlarmService;
import com.mycompany.teamalarm.service.AuthService;
import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.EventService;
import com.mycompany.teamalarm.service.FreeBusyService;
import com.mycompany.teamalarm.service.GroupInviteLinkService;
import com.mycompany.teamalarm.service.GroupService;
import com.mycompany.teamalarm.service.MeetingPollService;
import com.mycompany.teamalarm.service.NotificationService;
import com.mycompany.teamalarm.service.ServiceException;
import com.mycompany.teamalarm.service.TaskAlarmService;
import com.mycompany.teamalarm.service.TaskService;
import com.mycompany.teamalarm.service.UserPreferenceService;
import com.mycompany.teamalarm.util.JsonUtil;
import com.mycompany.teamalarm.ws.protocol.WsRequest;
import com.mycompany.teamalarm.ws.protocol.WsResponse;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bộ định tuyến trung tâm xử lý mọi gói tin JSON {@link WsRequest} từ Client,
 * gọi sang tầng Service, xử lý đồng bộ bù khi đăng nhập/reconnect, Presence, Force Logout,
 * Rate Limit và xác thực cookie HttpOnly trên WebSocket.
 */
public class WsMessageDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(WsMessageDispatcher.class);

    private static final Set<String> PUBLIC_ACTIONS = Set.of(
            "PING",
            "AUTH_REGISTER",
            "AUTH_LOGIN",
            "AUTH_RESUME"
    );

    private final AuthService authService;
    private final GroupService groupService;
    private final EventService eventService;
    private final FreeBusyService freeBusyService;
    private final NotificationService notificationService;
    private final SessionRegistry sessionRegistry;
    private final AuthRateLimiter rateLimiter;
    private final AlarmService alarmService;
    private final MeetingPollService meetingPollService;
    private final TaskService taskService;
    private final TaskAlarmService taskAlarmService;
    private GroupInviteLinkService groupInviteLinkService;
    private UserPreferenceService userPreferenceService;

    public void setGroupInviteLinkService(GroupInviteLinkService groupInviteLinkService) {
        this.groupInviteLinkService = groupInviteLinkService;
    }

    public void setUserPreferenceService(UserPreferenceService userPreferenceService) {
        this.userPreferenceService = userPreferenceService;
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry) {
        this(authService, groupService, eventService, null, notificationService,
                sessionRegistry, new AuthRateLimiter(), null, null);
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter) {
        this(authService, groupService, eventService, null, notificationService,
                sessionRegistry, rateLimiter, null, null);
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            FreeBusyService freeBusyService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter) {
        this(authService, groupService, eventService, freeBusyService, notificationService,
                sessionRegistry, rateLimiter, null, null);
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            FreeBusyService freeBusyService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter,
            AlarmService alarmService) {
        this(authService, groupService, eventService, freeBusyService, notificationService,
                sessionRegistry, rateLimiter, alarmService, null);
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            FreeBusyService freeBusyService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter,
            AlarmService alarmService,
            MeetingPollService meetingPollService) {
        this(authService, groupService, eventService, freeBusyService, notificationService,
                sessionRegistry, rateLimiter, alarmService, meetingPollService, null, null);
    }

    public WsMessageDispatcher(
            AuthService authService,
            GroupService groupService,
            EventService eventService,
            FreeBusyService freeBusyService,
            NotificationService notificationService,
            SessionRegistry sessionRegistry,
            AuthRateLimiter rateLimiter,
            AlarmService alarmService,
            MeetingPollService meetingPollService,
            TaskService taskService,
            TaskAlarmService taskAlarmService) {
        this.authService = authService;
        this.groupService = groupService;
        this.eventService = eventService;
        this.freeBusyService = freeBusyService;
        this.notificationService = notificationService;
        this.sessionRegistry = sessionRegistry;
        this.rateLimiter = (rateLimiter != null) ? rateLimiter : new AuthRateLimiter();
        this.alarmService = alarmService;
        this.meetingPollService = meetingPollService;
        this.taskService = taskService;
        this.taskAlarmService = taskAlarmService;
    }

    public WsResponse handleMessage(ClientConnection conn, String rawJson) {
        String requestId = null;
        String action = null;
        try {
            WsRequest req = JsonUtil.fromJson(rawJson, WsRequest.class);
            if (req == null || req.getAction() == null || req.getAction().isBlank()) {
                return WsResponse.error(null, null, ErrorCode.VALIDATION_ERROR,
                        "Gói tin JSON thiếu trường 'action'", null);
            }
            requestId = req.getRequestId();
            action = req.getAction().trim().toUpperCase();
            JsonObject payload = (req.getPayload() != null) ? req.getPayload() : new JsonObject();

            Long actorId = null;
            if (!PUBLIC_ACTIONS.contains(action)) {
                actorId = sessionRegistry.getUserId(conn);
                if (actorId == null) {
                    throw new ServiceException(ErrorCode.UNAUTHORIZED,
                            "Bạn cần đăng nhập trước khi thực hiện thao tác này");
                }
            }

            Object data = route(conn, action, actorId, payload);
            return WsResponse.ok(requestId, action, data);
        } catch (ServiceException ex) {
            return WsResponse.error(requestId, action, ex.getCode(), ex.getMessage(), ex.getDetails());
        } catch (JsonSyntaxException | IllegalArgumentException | DateTimeParseException ex) {
            return WsResponse.error(requestId, action, ErrorCode.VALIDATION_ERROR,
                    "Dữ liệu yêu cầu không hợp lệ: " + ex.getMessage(), null);
        } catch (Exception ex) {
            LOG.error("Lỗi không mong muốn khi xử lý action={}", action, ex);
            return WsResponse.error(requestId, action, ErrorCode.INTERNAL_ERROR,
                    "Lỗi nội bộ máy chủ", null);
        }
    }

    private Object route(ClientConnection conn, String action, Long actorId, JsonObject p) {
        return switch (action) {
            case "PING" -> Map.of("pong", true);

            // ---------------- Xác thực & Tài khoản ----------------
            case "AUTH_REGISTER" -> {
                rateLimiter.checkRegister(conn.getRemoteAddress());
                AuthService.AuthResult result = authService.register(
                        getString(p, "username", null),
                        getString(p, "email", null),
                        getString(p, "password", null),
                        getString(p, "fullName", null));
                yield completeAuthSession(conn, result.user(), result.token(), result.expiresAtEpochSec(), p);
            }
            case "AUTH_LOGIN" -> {
                String identifier = getString(p, "usernameOrEmail", null);
                rateLimiter.checkLogin(conn.getRemoteAddress(), identifier);
                AuthService.AuthResult result = authService.login(
                        identifier,
                        getString(p, "password", null));
                yield completeAuthSession(conn, result.user(), result.token(), result.expiresAtEpochSec(), p);
            }
            case "AUTH_RESUME" -> {
                String token = getString(p, "token", null);
                User user;
                if (token != null) {
                    user = authService.authenticateToken(token);
                    conn.setAuthenticatedUserId(user.getId());
                } else if (conn.getAuthenticatedUserId() != null) {
                    user = authService.getActiveUserById(conn.getAuthenticatedUserId());
                } else {
                    throw new ServiceException(ErrorCode.UNAUTHORIZED,
                            "Thiếu token hoặc cookie phiên đăng nhập");
                }
                yield completeAuthSession(conn, user, null, null, p);
            }
            case "AUTH_LOGOUT" -> {
                conn.setAuthenticatedUserId(null);
                SessionRegistry.UnbindResult unbind = sessionRegistry.unbind(conn);
                if (unbind.becameOffline()) {
                    broadcastPresenceChange(unbind.userId(), false);
                }
                yield Map.of("loggedOut", true);
            }
            case "AUTH_CHANGE_PASSWORD" -> {
                AuthService.AuthResult result = authService.changePassword(
                        actorId,
                        getString(p, "oldPassword", null),
                        getString(p, "newPassword", null));
                sessionRegistry.closeOtherSessions(
                        actorId,
                        conn,
                        "PASSWORD_CHANGED",
                        "Mật khẩu đã được thay đổi trên thiết bị khác");
                yield Map.of(
                        "user", result.user(),
                        "token", result.token(),
                        "expiresAtEpochSec", result.expiresAtEpochSec()
                );
            }
            case "USER_UPDATE_PROFILE" -> {
                User updated = authService.updateFullName(
                        actorId,
                        getString(p, "fullName", null));
                yield Map.of("user", updated);
            }
            case "USER_SEARCH" -> {
                String keyword = getString(p, "keyword", "");
                int limit = getInt(p, "limit", 20);
                yield Map.of("users", authService.searchActiveUsers(actorId, keyword, limit));
            }
            case "ADMIN_LIST_USERS" -> Map.of("users", authService.listAllUsersByAdmin(actorId));
            case "ADMIN_SET_USER_STATUS" -> {
                Long targetUserId = requireLong(p, "targetUserId");
                UserStatus newStatus = parseEnum(requireString(p, "status"), UserStatus.class, "status");
                User updated = authService.setUserStatusByAdmin(actorId, targetUserId, newStatus);
                if (newStatus == UserStatus.LOCKED) {
                    boolean wentOffline = sessionRegistry.forceLogoutUser(
                            targetUserId,
                            "ACCOUNT_LOCKED",
                            "Tài khoản của bạn đã bị khóa bởi quản trị viên");
                    if (wentOffline) {
                        broadcastPresenceChange(targetUserId, false);
                    }
                }
                yield Map.of("user", updated);
            }

            // ---------------- Nhóm & Phân quyền ----------------
            case "GROUP_ROLES" -> Map.of("roles", groupService.getAllRoles());
            case "GROUP_LIST" -> Map.of("groups", groupService.getMyGroups(actorId));
            case "GROUP_CREATE" -> Map.of("group", groupService.createGroup(
                    actorId,
                    getString(p, "name", null),
                    getString(p, "description", null)));
            case "GROUP_DETAIL" -> {
                Long groupId = requireLong(p, "groupId");
                Group group = groupService.getGroupDetail(actorId, groupId);
                List<GroupMember> members = groupService.getGroupMembers(actorId, groupId);
                List<Long> memberIds = members.stream().map(GroupMember::getUserId).toList();
                Set<Long> onlineUserIds = sessionRegistry.getOnlineUserIds(memberIds);
                yield Map.of(
                        "group", group,
                        "members", members,
                        "onlineUserIds", onlineUserIds
                );
            }
            case "GROUP_UPDATE" -> Map.of("group", groupService.updateGroup(
                    actorId,
                    requireLong(p, "groupId"),
                    getString(p, "name", null),
                    getString(p, "description", null)));
            case "GROUP_DELETE" -> {
                Long groupId = requireLong(p, "groupId");
                groupService.deleteGroup(actorId, groupId);
                yield Map.of("deleted", true, "groupId", groupId);
            }
            case "GROUP_INVITE" -> Map.of("invitation", groupService.inviteMember(
                    actorId,
                    requireLong(p, "groupId"),
                    requireString(p, "targetUsernameOrEmail"),
                    parseEnum(getString(p, "intendedRole", "EDITOR"), GroupRoleCode.class, "intendedRole")));
            case "GROUP_INVITATIONS_MY" -> Map.of("invitations", groupService.getMyPendingInvitations(actorId));
            case "GROUP_INVITATIONS_LIST" -> {
                Long groupId = requireLong(p, "groupId");
                String statusStr = getString(p, "status", null);
                InvitationStatus status = (statusStr == null)
                        ? null
                        : parseEnum(statusStr, InvitationStatus.class, "status");
                yield Map.of("invitations", groupService.getGroupInvitations(actorId, groupId, status));
            }
            case "GROUP_INVITE_ACCEPT" -> Map.of("member", groupService.acceptInvitation(
                    actorId,
                    requireLong(p, "invitationId")));
            case "GROUP_INVITE_REJECT" -> {
                groupService.rejectInvitation(actorId, requireLong(p, "invitationId"));
                yield Map.of("rejected", true);
            }
            case "GROUP_INVITE_CANCEL" -> {
                groupService.cancelInvitation(actorId, requireLong(p, "invitationId"));
                yield Map.of("cancelled", true);
            }
            case "GROUP_INVITE_LINK_CREATE" -> {
                if (groupInviteLinkService == null) {
                    throw new ServiceException(ErrorCode.SERVICE_UNAVAILABLE, "Dịch vụ link mời chưa sẵn sàng");
                }
                Long groupId = requireLong(p, "groupId");
                GroupRoleCode role = parseEnum(getString(p, "intendedRole", "EDITOR"), GroupRoleCode.class, "intendedRole");
                Integer expiresInHours = (p.has("expiresInHours") && !p.get("expiresInHours").isJsonNull())
                        ? p.get("expiresInHours").getAsInt() : null;
                Integer maxUses = (p.has("maxUses") && !p.get("maxUses").isJsonNull())
                        ? p.get("maxUses").getAsInt() : null;
                yield Map.of("link", groupInviteLinkService.createInviteLink(actorId, groupId, role, expiresInHours, maxUses));
            }
            case "GROUP_INVITE_LINK_LIST" -> {
                if (groupInviteLinkService == null) {
                    throw new ServiceException(ErrorCode.SERVICE_UNAVAILABLE, "Dịch vụ link mời chưa sẵn sàng");
                }
                yield Map.of("links", groupInviteLinkService.listGroupInviteLinks(actorId, requireLong(p, "groupId")));
            }
            case "GROUP_INVITE_LINK_REVOKE" -> {
                if (groupInviteLinkService == null) {
                    throw new ServiceException(ErrorCode.SERVICE_UNAVAILABLE, "Dịch vụ link mời chưa sẵn sàng");
                }
                yield Map.of("link", groupInviteLinkService.revokeInviteLink(actorId, requireLong(p, "linkId")));
            }
            case "GROUP_MEMBER_ROLE" -> Map.of("member", groupService.changeMemberRole(
                    actorId,
                    requireLong(p, "groupId"),
                    requireLong(p, "targetUserId"),
                    parseEnum(requireString(p, "newRole"), GroupRoleCode.class, "newRole")));
            case "GROUP_MEMBER_REMOVE" -> {
                groupService.removeMember(actorId, requireLong(p, "groupId"), requireLong(p, "targetUserId"));
                yield Map.of("removed", true);
            }
            case "GROUP_LEAVE" -> {
                groupService.leaveGroup(actorId, requireLong(p, "groupId"));
                yield Map.of("left", true);
            }
            case "GROUP_TRANSFER_OWNER" -> {
                groupService.transferOwnership(actorId, requireLong(p, "groupId"), requireLong(p, "newOwnerId"));
                yield Map.of("transferred", true);
            }

            // ---------------- Lịch trình & RSVP ----------------
            case "CALENDAR_UNIFIED" -> Map.of("events", eventService.getUnifiedCalendar(
                    actorId,
                    requireDateTime(p, "from"),
                    requireDateTime(p, "to"),
                    getBoolean(p, "includeCancelled", false)));
            case "CALENDAR_PERSONAL" -> Map.of("events", eventService.getPersonalCalendar(
                    actorId,
                    requireDateTime(p, "from"),
                    requireDateTime(p, "to"),
                    getBoolean(p, "includeCancelled", false)));
            case "CALENDAR_GROUP" -> Map.of("events", eventService.getGroupCalendar(
                    actorId,
                    requireLong(p, "groupId"),
                    requireDateTime(p, "from"),
                    requireDateTime(p, "to"),
                    getBoolean(p, "includeCancelled", false)));
            case "CALENDAR_DELTA_SYNC" -> Map.of("events", eventService.getDeltaSync(
                    actorId,
                    requireDateTime(p, "since")));
            case "EVENT_SEARCH" -> {
                String rsvpStr = getString(p, "rsvpStatus", null);
                RsvpStatus rsvp = (rsvpStr == null)
                        ? null
                        : parseEnum(rsvpStr, RsvpStatus.class, "rsvpStatus");
                yield Map.of("events", eventService.searchEvents(
                        actorId,
                        getString(p, "keyword", ""),
                        getOptionalLong(p, "groupId"),
                        rsvp,
                        getBoolean(p, "includeCancelled", false),
                        getInt(p, "limit", 30)));
            }
            case "EVENT_DETAIL" -> Map.of("event", eventService.getEventDetail(actorId, requireLong(p, "eventId")));
            case "EVENT_CREATE" -> {
                EventService.CreateEventRequest req = new EventService.CreateEventRequest(
                        getOptionalLong(p, "groupId"),
                        getString(p, "title", null),
                        getString(p, "description", null),
                        getString(p, "location", null),
                        getString(p, "color", null),
                        requireDateTime(p, "startTime"),
                        requireDateTime(p, "endTime"),
                        parseReminders(p),
                        getString(p, "recurrenceRule", null),
                        getString(p, "recurrenceTimezone", null),
                        getString(p, "meetingUrl", null));
                yield Map.of("event", eventService.createEvent(actorId, req));
            }
            case "EVENT_UPDATE" -> {
                String statusStr = getString(p, "status", null);
                EventStatus status = (statusStr == null)
                        ? null
                        : parseEnum(statusStr, EventStatus.class, "status");
                String scopeStr = getString(p, "editScope", null);
                RecurrenceEditScope editScope = (scopeStr == null)
                        ? null
                        : parseEnum(scopeStr, RecurrenceEditScope.class, "editScope");
                String occStartStr = getString(p, "occurrenceStart", null);
                OffsetDateTime occurrenceStart = (occStartStr == null) ? null : OffsetDateTime.parse(occStartStr);
                String recurrenceRule = p.has("recurrenceRule")
                        ? (p.get("recurrenceRule").isJsonNull() ? "" : p.get("recurrenceRule").getAsString())
                        : null;
                String meetingUrl = p.has("meetingUrl")
                        ? (p.get("meetingUrl").isJsonNull() ? null : p.get("meetingUrl").getAsString())
                        : null;
                EventService.UpdateEventRequest req = new EventService.UpdateEventRequest(
                        requireLong(p, "id"),
                        requireLong(p, "expectedVersion"),
                        getString(p, "title", null),
                        getString(p, "description", null),
                        getString(p, "location", null),
                        getString(p, "color", null),
                        requireDateTime(p, "startTime"),
                        requireDateTime(p, "endTime"),
                        status,
                        parseReminders(p),
                        recurrenceRule,
                        getString(p, "recurrenceTimezone", null),
                        editScope,
                        occurrenceStart,
                        meetingUrl);
                yield Map.of("event", eventService.updateEvent(actorId, req));
            }
            case "EVENT_CANCEL" -> {
                String scopeStr = getString(p, "editScope", null);
                RecurrenceEditScope editScope = (scopeStr == null)
                        ? null
                        : parseEnum(scopeStr, RecurrenceEditScope.class, "editScope");
                String occStartStr = getString(p, "occurrenceStart", null);
                OffsetDateTime occurrenceStart = (occStartStr == null) ? null : OffsetDateTime.parse(occStartStr);
                yield Map.of("event", eventService.cancelEvent(
                        actorId,
                        requireLong(p, "eventId"),
                        requireLong(p, "expectedVersion"),
                        editScope,
                        occurrenceStart));
            }
            case "EVENT_DELETE" -> {
                Long eventId = requireLong(p, "eventId");
                String scopeStr = getString(p, "editScope", null);
                RecurrenceEditScope editScope = (scopeStr == null)
                        ? null
                        : parseEnum(scopeStr, RecurrenceEditScope.class, "editScope");
                String occStartStr = getString(p, "occurrenceStart", null);
                OffsetDateTime occurrenceStart = (occStartStr == null) ? null : OffsetDateTime.parse(occStartStr);
                eventService.hardDeleteEvent(actorId, eventId, editScope, occurrenceStart);
                yield Map.of("deleted", true, "eventId", eventId);
            }
            case "EVENT_CHECK_CONFLICTS" -> {
                if (freeBusyService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ kiểm tra trùng lịch chưa được khởi tạo");
                }
                String occStartStr = getString(p, "excludeOccurrenceStart", null);
                OffsetDateTime excludeOccStart = (occStartStr == null) ? null : OffsetDateTime.parse(occStartStr);
                yield freeBusyService.checkConflicts(
                        actorId,
                        getOptionalLong(p, "groupId"),
                        requireDateTime(p, "startTime"),
                        requireDateTime(p, "endTime"),
                        getOptionalLong(p, "excludeEventId"),
                        excludeOccStart);
            }
            case "GROUP_FREE_BUSY" -> {
                if (freeBusyService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ tìm giờ trống chưa được khởi tạo");
                }
                List<Long> filterUserIds = null;
                if (p.has("userIds") && p.get("userIds").isJsonArray()) {
                    filterUserIds = new ArrayList<>();
                    for (JsonElement el : p.getAsJsonArray("userIds")) {
                        if (el != null && !el.isJsonNull()) {
                            filterUserIds.add(el.getAsLong());
                        }
                    }
                }
                yield freeBusyService.getGroupFreeBusy(
                        actorId,
                        requireLong(p, "groupId"),
                        requireDateTime(p, "from"),
                        requireDateTime(p, "to"),
                        getInt(p, "durationMinutes", 60),
                        getInt(p, "workDayStartHour", 7),
                        getInt(p, "workDayEndHour", 21),
                        getString(p, "timezone", "Asia/Ho_Chi_Minh"),
                        getOptionalLong(p, "excludeEventId"),
                        filterUserIds);
            }
            case "EVENT_RSVP" -> {
                Long eventId = requireLong(p, "eventId");
                RsvpStatus rsvp = parseEnum(requireString(p, "rsvpStatus"), RsvpStatus.class, "rsvpStatus");
                Map<RsvpStatus, Integer> stats = eventService.respondRsvp(actorId, eventId, rsvp);
                yield Map.of(
                        "eventId", eventId,
                        "rsvpStatus", rsvp,
                        "stats", stats
                );
            }

            // ---------------- Báo thức nhóm (Team Alarm) ----------------
            case "ALARM_ACK" -> {
                if (alarmService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ báo thức chưa được khởi tạo");
                }
                AlarmService.AlarmStatusView view = alarmService.acknowledge(actorId, requireLong(p, "firingId"));
                yield Map.of("firing", view.firing(), "teamRoster", view.teamRoster());
            }
            case "ALARM_SNOOZE" -> {
                if (alarmService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ báo thức chưa được khởi tạo");
                }
                AlarmService.AlarmStatusView view = alarmService.snooze(
                        actorId, requireLong(p, "firingId"), getInt(p, "snoozeMinutes", 5));
                yield Map.of("firing", view.firing(), "teamRoster", view.teamRoster());
            }
            case "ALARM_PING" -> {
                if (alarmService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ báo thức chưa được khởi tạo");
                }
                AlarmService.AlarmStatusView view = alarmService.pingRecipient(
                        actorId, requireLong(p, "firingId"), requireLong(p, "targetUserId"));
                yield Map.of("firing", view.firing(), "teamRoster", view.teamRoster());
            }
            case "ALARM_EVENT_STATUS" -> {
                if (alarmService == null) {
                    throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ báo thức chưa được khởi tạo");
                }
                String occStartStr = getString(p, "occurrenceStart", null);
                OffsetDateTime occStart = (occStartStr == null) ? null : OffsetDateTime.parse(occStartStr);
                Optional<AlarmService.AlarmStatusView> viewOpt =
                        alarmService.getEventAlarmStatus(actorId, requireLong(p, "eventId"), occStart);
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("firing", viewOpt.map(AlarmService.AlarmStatusView::firing).orElse(null));
                resp.put("teamRoster", viewOpt.map(AlarmService.AlarmStatusView::teamRoster).orElse(List.of()));
                yield resp;
            }

            // ---------------- Bình chọn giờ họp (Meeting Polls) ----------------
            case "POLL_LIST" -> {
                requirePollService();
                String statusStr = getString(p, "status", null);
                PollStatus status = (statusStr == null) ? null : parseEnum(statusStr, PollStatus.class, "status");
                MeetingPollService.PollListResult res = meetingPollService.listPolls(
                        actorId, getOptionalLong(p, "groupId"), status);
                yield Map.of("polls", res.polls(), "unvotedOpenCount", res.unvotedOpenCount());
            }
            case "POLL_DETAIL" -> {
                requirePollService();
                yield Map.of("poll", meetingPollService.getPollDetail(actorId, requireLong(p, "pollId")));
            }
            case "POLL_CREATE" -> {
                requirePollService();
                String dlStr = getString(p, "deadlineAt", null);
                OffsetDateTime deadlineAt = (dlStr == null) ? null : OffsetDateTime.parse(dlStr);
                MeetingPollService.CreatePollRequest req = new MeetingPollService.CreatePollRequest(
                        requireLong(p, "groupId"),
                        getString(p, "title", null),
                        getString(p, "description", null),
                        getString(p, "location", null),
                        getString(p, "color", null),
                        getInt(p, "durationMinutes", 60),
                        deadlineAt,
                        parsePollOptions(p),
                        getString(p, "meetingUrl", null));
                yield Map.of("poll", meetingPollService.createPoll(actorId, req));
            }
            case "POLL_VOTE" -> {
                requirePollService();
                yield Map.of("poll", meetingPollService.castVotes(
                        actorId, requireLong(p, "pollId"), parsePollVotes(p)));
            }
            case "POLL_CLOSE" -> {
                requirePollService();
                yield Map.of("poll", meetingPollService.closePoll(actorId, requireLong(p, "pollId")));
            }
            case "POLL_REOPEN" -> {
                requirePollService();
                yield Map.of("poll", meetingPollService.reopenPoll(actorId, requireLong(p, "pollId")));
            }
            case "POLL_FINALIZE" -> {
                requirePollService();
                MeetingPollService.FinalizePollRequest req = new MeetingPollService.FinalizePollRequest(
                        requireLong(p, "pollId"),
                        requireLong(p, "optionId"),
                        getString(p, "title", null),
                        p.has("description") ? (p.get("description").isJsonNull() ? "" : p.get("description").getAsString()) : null,
                        p.has("location") ? (p.get("location").isJsonNull() ? "" : p.get("location").getAsString()) : null,
                        getString(p, "color", null),
                        parseReminders(p),
                        p.has("meetingUrl") ? (p.get("meetingUrl").isJsonNull() ? null : p.get("meetingUrl").getAsString()) : null);
                MeetingPollService.FinalizePollResult res = meetingPollService.finalizePoll(actorId, req);
                yield Map.of("poll", res.poll(), "event", res.event());
            }
            case "POLL_DELETE" -> {
                requirePollService();
                Long pollId = requireLong(p, "pollId");
                meetingPollService.deletePoll(actorId, pollId);
                yield Map.of("deleted", true, "pollId", pollId);
            }

            // ---------------- Công việc (Tasks & Checklist & Task Alarms) ----------------
            case "TASK_LIST" -> {
                requireTaskService();
                String scope = getString(p, "scope", "ALL");
                Long groupId = getOptionalLong(p, "groupId");
                Long eventId = getOptionalLong(p, "eventId");
                List<TaskStatus> statuses = parseTaskStatuses(p);
                TaskPriority priority = p.has("priority") && !p.get("priority").isJsonNull()
                        ? parseEnum(p.get("priority").getAsString(), TaskPriority.class, "priority")
                        : null;
                boolean overdueOnly = getBoolean(p, "overdueOnly", false);
                boolean unassignedOnly = getBoolean(p, "unassignedOnly", false);
                OffsetDateTime dueFrom = p.has("dueFrom") && !p.get("dueFrom").isJsonNull()
                        ? OffsetDateTime.parse(p.get("dueFrom").getAsString()) : null;
                OffsetDateTime dueTo = p.has("dueTo") && !p.get("dueTo").isJsonNull()
                        ? OffsetDateTime.parse(p.get("dueTo").getAsString()) : null;
                String query = getString(p, "query", null);
                List<Task> tasks = taskService.listTasks(actorId,
                        new TaskDao.TaskFilter(scope, groupId, eventId, statuses, priority, overdueOnly, unassignedOnly, dueFrom, dueTo, query));
                OffsetDateTime dayEnd = p.has("todayEnd") && !p.get("todayEnd").isJsonNull()
                        ? OffsetDateTime.parse(p.get("todayEnd").getAsString()) : null;
                yield Map.of("tasks", tasks, "badgeCount", taskService.countBadgeForUser(actorId, dayEnd));
            }
            case "TASK_DETAIL" -> {
                requireTaskService();
                yield Map.of("task", taskService.getTaskDetail(actorId, requireLong(p, "taskId")));
            }
            case "TASK_CREATE" -> {
                requireTaskService();
                TaskPriority priority = p.has("priority") && !p.get("priority").isJsonNull()
                        ? parseEnum(p.get("priority").getAsString(), TaskPriority.class, "priority")
                        : TaskPriority.MEDIUM;
                OffsetDateTime dueAt = p.has("dueAt") && !p.get("dueAt").isJsonNull()
                        ? OffsetDateTime.parse(p.get("dueAt").getAsString()) : null;
                Task created = taskService.createTask(actorId, new TaskService.CreateTaskRequest(
                        getOptionalLong(p, "groupId"),
                        getOptionalLong(p, "eventId"),
                        getOptionalLong(p, "assigneeId"),
                        requireString(p, "title"),
                        getString(p, "description", null),
                        priority,
                        dueAt,
                        parseTaskReminders(p),
                        parseStringList(p, "checklistTitles")));
                yield Map.of("task", created);
            }
            case "TASK_UPDATE" -> {
                requireTaskService();
                TaskPriority priority = p.has("priority") && !p.get("priority").isJsonNull()
                        ? parseEnum(p.get("priority").getAsString(), TaskPriority.class, "priority") : null;
                TaskStatus status = p.has("status") && !p.get("status").isJsonNull()
                        ? parseEnum(p.get("status").getAsString(), TaskStatus.class, "status") : null;
                OffsetDateTime dueAt = p.has("dueAt") && !p.get("dueAt").isJsonNull()
                        ? OffsetDateTime.parse(p.get("dueAt").getAsString()) : null;
                Task updated = taskService.updateTask(actorId, new TaskService.UpdateTaskRequest(
                        requireLong(p, "taskId"),
                        requireLong(p, "expectedVersion"),
                        getString(p, "title", null),
                        getString(p, "description", null),
                        p.has("description"),
                        priority,
                        status,
                        getOptionalLong(p, "assigneeId"),
                        getBoolean(p, "clearAssignee", false),
                        dueAt,
                        getBoolean(p, "clearDueAt", false),
                        parseTaskReminders(p),
                        p.has("reminders")));
                yield Map.of("task", updated);
            }
            case "TASK_UPDATE_STATUS" -> {
                requireTaskService();
                TaskStatus status = parseEnum(requireString(p, "status"), TaskStatus.class, "status");
                Task updated = taskService.updateStatus(
                        actorId, requireLong(p, "taskId"), requireLong(p, "expectedVersion"), status);
                yield Map.of("task", updated);
            }
            case "TASK_CLAIM" -> {
                requireTaskService();
                Task claimed = taskService.claimTask(
                        actorId, requireLong(p, "taskId"), requireLong(p, "expectedVersion"));
                yield Map.of("task", claimed);
            }
            case "TASK_DELETE" -> {
                requireTaskService();
                Long taskId = requireLong(p, "taskId");
                taskService.deleteTask(actorId, taskId);
                yield Map.of("deleted", true, "taskId", taskId);
            }
            case "TASK_CHECKLIST_ADD" -> {
                requireTaskService();
                yield taskService.addChecklistItem(actorId, requireLong(p, "taskId"), requireString(p, "title"));
            }
            case "TASK_CHECKLIST_UPDATE" -> {
                requireTaskService();
                Integer sortOrder = p.has("sortOrder") && !p.get("sortOrder").isJsonNull()
                        ? p.get("sortOrder").getAsInt() : null;
                Boolean completed = p.has("isCompleted") && !p.get("isCompleted").isJsonNull()
                        ? p.get("isCompleted").getAsBoolean() : null;
                TaskService.ChecklistUpdateResult res = taskService.updateChecklistItem(
                        actorId,
                        requireLong(p, "taskId"),
                        requireLong(p, "itemId"),
                        p.has("title") && !p.get("title").isJsonNull() ? p.get("title").getAsString() : null,
                        completed,
                        sortOrder);
                yield Map.of("item", res.item(), "allCompleted", res.allCompleted(), "taskVersion", res.taskVersion());
            }
            case "TASK_CHECKLIST_DELETE" -> {
                requireTaskService();
                Long itemId = requireLong(p, "itemId");
                taskService.deleteChecklistItem(actorId, requireLong(p, "taskId"), itemId);
                yield Map.of("deleted", true, "itemId", itemId);
            }
            case "TASK_TIMEBLOCK_CREATE" -> {
                requireTaskService();
                TaskService.TimeblockResult res = taskService.createTimeblock(actorId, new TaskService.TimeblockRequest(
                        requireLong(p, "taskId"),
                        requireDateTime(p, "startTime"),
                        requireDateTime(p, "endTime"),
                        getString(p, "scope", "PERSONAL"),
                        getString(p, "title", null),
                        getString(p, "color", null),
                        parseReminders(p)));
                yield Map.of("task", res.task(), "event", res.event());
            }
            case "TASK_TIMEBLOCK_UNLINK" -> {
                requireTaskService();
                yield Map.of("task", taskService.unlinkTimeblock(actorId, requireLong(p, "taskId")));
            }
            case "TASK_PING" -> {
                requireTaskAlarmService();
                TaskAlarmService.PingResult res = taskAlarmService.pingTask(actorId, requireLong(p, "taskId"));
                yield Map.of(
                        "firingId", res.firingId(),
                        "pingedUserIds", res.pingedUserIds(),
                        "cooldownSeconds", res.cooldownSeconds());
            }
            case "TASK_ALARM_ACK" -> {
                requireTaskAlarmService();
                Long firingId = requireLong(p, "firingId");
                taskAlarmService.acknowledge(actorId, firingId);
                yield Map.of("firingId", firingId);
            }
            case "TASK_ALARM_SNOOZE" -> {
                requireTaskAlarmService();
                Long firingId = requireLong(p, "firingId");
                int snoozeMinutes = getInt(p, "snoozeMinutes", 5);
                OffsetDateTime snoozeUntil = taskAlarmService.snooze(actorId, firingId, snoozeMinutes);
                yield Map.of("firingId", firingId, "snoozeUntil", snoozeUntil);
            }
            case "TASK_ALARM_COMPLETE" -> {
                requireTaskAlarmService();
                Task completed = taskAlarmService.completeFromAlarm(actorId, requireLong(p, "firingId"));
                yield Map.of("task", completed);
            }

            // ---------------- Thông báo ----------------
            case "NOTIFICATION_LIST" -> Map.of(
                    "notifications", notificationService.getRecent(
                            actorId,
                            getInt(p, "limit", 50),
                            getBoolean(p, "unreadOnly", false)),
                    "unreadCount", notificationService.countUnread(actorId)
            );
            case "NOTIFICATION_MARK_READ" -> {
                boolean updated = notificationService.markRead(actorId, requireLong(p, "notificationId"));
                yield Map.of(
                        "updated", updated,
                        "unreadCount", notificationService.countUnread(actorId)
                );
            }
            case "NOTIFICATION_MARK_ALL_READ" -> {
                int updatedCount = notificationService.markAllRead(actorId);
                yield Map.of(
                        "updatedCount", updatedCount,
                        "unreadCount", 0L
                );
            }

            default -> throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Action không được hỗ trợ: " + action);
        };
    }

    /**
     * Gắn socket vào userId, đẩy bù thông báo chưa nhận (is_delivered = FALSE)
     * và tùy chọn đồng bộ Delta lịch trình nếu client gửi kèm lastSyncAt.
     */
    private Map<String, Object> completeAuthSession(
            ClientConnection conn,
            User user,
            String token,
            Long expiresAtEpochSec,
            JsonObject payload) {
        conn.setAuthenticatedUserId(user.getId());
        SessionRegistry.BindResult bindResult = sessionRegistry.bind(conn, user.getId());

        List<Notification> undelivered = notificationService.getUndelivered(user.getId());
        if (!undelivered.isEmpty()) {
            List<Long> ids = undelivered.stream().map(Notification::getId).toList();
            notificationService.markDeliveredBatch(ids);
        }
        long unreadCount = notificationService.countUnread(user.getId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("user", user);
        data.put("wsSessionId", conn.getId());
        if (token != null) {
            data.put("token", token);
        }
        if (expiresAtEpochSec != null) {
            data.put("expiresAtEpochSec", expiresAtEpochSec);
        }
        data.put("undeliveredNotifications", undelivered);
        data.put("unreadCount", unreadCount);

        if (alarmService != null) {
            List<com.mycompany.teamalarm.realtime.RealtimePublisher.AlarmTriggerMessage> catchUp =
                    alarmService.getCatchUpAlarmsForUser(user.getId());
            List<Map<String, Object>> activeAlarmsPayload = catchUp.stream()
                    .map(WsRealtimePublisher::toAlarmTriggerPayload)
                    .toList();
            data.put("activeAlarms", activeAlarmsPayload);
        }
        if (meetingPollService != null) {
            data.put("unvotedOpenPollCount", meetingPollService.countUnvotedOpenPolls(user.getId()));
        }
        if (taskAlarmService != null) {
            List<Map<String, Object>> taskAlarmsPayload = taskAlarmService.getCatchUpAlarmsForUser(user.getId()).stream()
                    .map(WsRealtimePublisher::toTaskAlarmTriggerPayload)
                    .toList();
            data.put("activeTaskAlarms", taskAlarmsPayload);
        }
        if (taskService != null) {
            data.put("taskBadgeCount", taskService.countBadgeForUser(user.getId(), null));
        }
        if (userPreferenceService != null) {
            data.put("preferences", userPreferenceService.getPreferences(user.getId()));
        }

        String lastSyncAtStr = getString(payload, "lastSyncAt", null);
        if (lastSyncAtStr != null) {
            OffsetDateTime lastSyncAt = OffsetDateTime.parse(lastSyncAtStr);
            List<Event> deltaEvents = eventService.getDeltaSync(user.getId(), lastSyncAt);
            data.put("deltaEvents", deltaEvents);
        }

        if (bindResult.previousBecameOffline()) {
            broadcastPresenceChange(bindResult.previousUserId(), false);
        }
        if (bindResult.becameOnline()) {
            broadcastPresenceChange(user.getId(), true);
        }
        return data;
    }

    /**
     * Phát PRESENCE_CHANGED (online/offline) tới các thành viên đang online trong mọi nhóm chung của userId.
     */
    public void broadcastPresenceChange(Long userId, boolean online) {
        if (userId == null) {
            return;
        }
        try {
            List<Group> groups = groupService.getMyGroups(userId);
            if (groups.isEmpty()) {
                return;
            }
            List<Long> groupIds = new ArrayList<>(groups.size());
            Set<Long> peerIds = new LinkedHashSet<>();
            for (Group g : groups) {
                groupIds.add(g.getId());
                for (GroupMember m : groupService.getGroupMembers(userId, g.getId())) {
                    if (!m.getUserId().equals(userId)) {
                        peerIds.add(m.getUserId());
                    }
                }
            }
            if (!peerIds.isEmpty()) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("userId", userId);
                data.put("online", online);
                data.put("groupIds", groupIds);
                sessionRegistry.broadcastPush(peerIds, "PRESENCE_CHANGED", data);
            }
        } catch (RuntimeException e) {
            LOG.warn("Không thể phát PRESENCE_CHANGED cho userId={}: {}", userId, e.getMessage());
        }
    }

    private void requirePollService() {
        if (meetingPollService == null) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ bình chọn giờ họp chưa được khởi tạo");
        }
    }

    private static List<MeetingPollService.TimeSlotInput> parsePollOptions(JsonObject payload) {
        if (!payload.has("options") || !payload.get("options").isJsonArray()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường 'options' phải là mảng JSON");
        }
        JsonArray arr = payload.getAsJsonArray("options");
        List<MeetingPollService.TimeSlotInput> list = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (!item.isJsonObject()) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mỗi khung giờ ứng viên phải là đối tượng JSON");
            }
            JsonObject obj = item.getAsJsonObject();
            list.add(new MeetingPollService.TimeSlotInput(
                    requireDateTime(obj, "startTime"),
                    requireDateTime(obj, "endTime")));
        }
        return list;
    }

    private void requireTaskService() {
        if (taskService == null) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ công việc chưa được khởi tạo");
        }
    }

    private void requireTaskAlarmService() {
        if (taskAlarmService == null) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Dịch vụ báo thức công việc chưa được khởi tạo");
        }
    }

    private static List<TaskStatus> parseTaskStatuses(JsonObject payload) {
        if (!payload.has("statuses") || payload.get("statuses").isJsonNull()) {
            return null;
        }
        JsonArray arr = payload.getAsJsonArray("statuses");
        List<TaskStatus> list = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (!el.isJsonNull()) {
                list.add(parseEnum(el.getAsString(), TaskStatus.class, "statuses"));
            }
        }
        return list;
    }

    private static List<TaskReminderDao.ReminderSlot> parseTaskReminders(JsonObject payload) {
        List<EventReminderDao.ReminderSlot> slots = parseReminders(payload);
        if (slots == null) return null;
        return slots.stream()
                .map(s -> new TaskReminderDao.ReminderSlot(s.remindBeforeMinutes(), s.channel()))
                .toList();
    }

    private static List<String> parseStringList(JsonObject payload, String key) {
        if (!payload.has(key) || payload.get(key).isJsonNull()) {
            return null;
        }
        JsonArray arr = payload.getAsJsonArray(key);
        List<String> list = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (!el.isJsonNull()) {
                list.add(el.getAsString());
            }
        }
        return list;
    }

    private static List<MeetingPollService.VoteEntry> parsePollVotes(JsonObject payload) {
        if (!payload.has("votes") || !payload.get("votes").isJsonArray()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường 'votes' phải là mảng JSON");
        }
        JsonArray arr = payload.getAsJsonArray("votes");
        List<MeetingPollService.VoteEntry> list = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (!item.isJsonObject()) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mỗi phiếu bầu phải là đối tượng JSON");
            }
            JsonObject obj = item.getAsJsonObject();
            Long optionId = requireLong(obj, "optionId");
            PollVoteValue val = null;
            if (obj.has("voteValue") && !obj.get("voteValue").isJsonNull()) {
                val = parseEnum(obj.get("voteValue").getAsString(), PollVoteValue.class, "voteValue");
            }
            list.add(new MeetingPollService.VoteEntry(optionId, val));
        }
        return list;
    }

    private static List<EventReminderDao.ReminderSlot> parseReminders(JsonObject payload) {
        if (!payload.has("reminders") || payload.get("reminders").isJsonNull()) {
            return null;
        }
        JsonElement el = payload.get("reminders");
        if (!el.isJsonArray()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trường 'reminders' phải là mảng JSON");
        }
        JsonArray arr = el.getAsJsonArray();
        List<EventReminderDao.ReminderSlot> slots = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (!item.isJsonObject()) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mỗi phần tử trong 'reminders' phải là đối tượng JSON");
            }
            JsonObject obj = item.getAsJsonObject();
            if (!obj.has("remindBeforeMinutes") || obj.get("remindBeforeMinutes").isJsonNull()) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu trường 'remindBeforeMinutes' trong reminders");
            }
            int minutes = obj.get("remindBeforeMinutes").getAsInt();
            String chStr = getString(obj, "channel", "WEBSOCKET");
            ReminderChannel channel = parseEnum(chStr, ReminderChannel.class, "channel");
            slots.add(new EventReminderDao.ReminderSlot(minutes, channel));
        }
        return slots;
    }

    private static String getString(JsonObject obj, String key, String defaultVal) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return defaultVal;
        }
        String val = obj.get(key).getAsString();
        return (val == null || val.isBlank()) ? defaultVal : val.trim();
    }

    private static String requireString(JsonObject obj, String key) {
        String val = getString(obj, key, null);
        if (val == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu trường bắt buộc: " + key);
        }
        return val;
    }

    private static Long getOptionalLong(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsLong();
    }

    private static Long requireLong(JsonObject obj, String key) {
        Long val = getOptionalLong(obj, key);
        if (val == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu trường số bắt buộc: " + key);
        }
        return val;
    }

    private static int getInt(JsonObject obj, String key, int defaultVal) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return defaultVal;
        }
        return obj.get(key).getAsInt();
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean defaultVal) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return defaultVal;
        }
        return obj.get(key).getAsBoolean();
    }

    private static OffsetDateTime requireDateTime(JsonObject obj, String key) {
        String raw = requireString(obj, key);
        return OffsetDateTime.parse(raw);
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumClass, String fieldName) {
        try {
            return Enum.valueOf(enumClass, raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            String allowed = java.util.Arrays.stream(enumClass.getEnumConstants())
                    .map(Enum::name)
                    .collect(Collectors.joining(", "));
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Giá trị '" + raw + "' không hợp lệ cho trường '" + fieldName + "' (chấp nhận: " + allowed + ")");
        }
    }
}
