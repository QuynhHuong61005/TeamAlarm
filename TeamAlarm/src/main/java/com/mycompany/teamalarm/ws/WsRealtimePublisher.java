package com.mycompany.teamalarm.ws;

import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserPreferences;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.service.NotificationService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cài đặt thật của {@link RealtimePublisher} đẩy sự kiện qua WebSocket.
 * Chỉ đánh dấu is_delivered = TRUE khi có ít nhất 1 socket của người nhận gửi thành công.
 */
public class WsRealtimePublisher implements RealtimePublisher {

    private static final Logger LOG = LoggerFactory.getLogger(WsRealtimePublisher.class);

    private final SessionRegistry sessionRegistry;
    private final NotificationService notificationService;

    public WsRealtimePublisher(SessionRegistry sessionRegistry, NotificationService notificationService) {
        this.sessionRegistry = sessionRegistry;
        this.notificationService = notificationService;
    }

    @Override
    public void onNotificationsCreated(List<Notification> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return;
        }
        List<Long> deliveredIds = new ArrayList<>();
        for (Notification n : notifications) {
            boolean sent = sessionRegistry.sendPush(n.getUserId(), "NOTIFICATION_NEW", Map.of("notification", n));
            if (sent && n.getId() != null) {
                deliveredIds.add(n.getId());
            }
        }

        if (!deliveredIds.isEmpty()) {
            try {
                notificationService.markDeliveredBatch(deliveredIds);
            } catch (RuntimeException e) {
                LOG.error("Không thể cập nhật trạng thái is_delivered cho lô thông báo {}: {}", deliveredIds, e.getMessage());
            }
        }
    }

    @Override
    public void onEventChanged(String changeType, Event event, Set<Long> targetUserIds) {
        if (event == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("changeType", changeType);
        data.put("event", event);
        sessionRegistry.broadcastPush(targetUserIds, "EVENT_CHANGED", data);
    }

    @Override
    public void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds) {
        if (groupId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("changeType", changeType);
        data.put("groupId", groupId);
        sessionRegistry.broadcastPush(targetUserIds, "GROUP_CHANGED", data);
    }

    @Override
    public void onReminderTriggered(EventReminder reminder, Set<Long> targetUserIds) {
        if (reminder == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reminderId", reminder.getId());
        data.put("eventId", reminder.getEventId());
        data.put("remindBeforeMinutes", reminder.getRemindBeforeMinutes());
        data.put("channel", reminder.getChannel() != null ? reminder.getChannel().name() : null);
        data.put("eventTitle", reminder.getEventTitle());
        data.put("eventDescription", reminder.getEventDescription());
        data.put("eventLocation", reminder.getEventLocation());
        data.put("eventMeetingUrl", reminder.getEventMeetingUrl());
        data.put("eventStartTime", reminder.getEventStartTime());
        data.put("eventEndTime", reminder.getEventEndTime());
        data.put("groupId", reminder.getGroupId());
        data.put("groupName", reminder.getGroupName());
        sessionRegistry.broadcastPush(targetUserIds, "REMINDER_TRIGGERED", data);
    }

    @Override
    public void onAlarmTriggered(AlarmTriggerMessage alarm, Set<Long> targetUserIds) {
        if (alarm == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = toAlarmTriggerPayload(alarm);
        sessionRegistry.broadcastPush(targetUserIds, "REMINDER_TRIGGERED", data);
    }

    @Override
    public void onAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
        if (firingId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("firingId", firingId);
        data.put("reason", reason);
        if (snoozeUntil != null) {
            data.put("snoozeUntil", snoozeUntil);
        }
        sessionRegistry.broadcastPush(targetUserIds, "ALARM_DISMISSED", data);
    }

    @Override
    public void onAlarmStateChanged(
            Long firingId,
            Long eventId,
            OffsetDateTime occurrenceStart,
            List<AlarmRecipientState> teamRoster,
            Set<Long> targetUserIds) {
        if (firingId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("firingId", firingId);
        data.put("eventId", eventId);
        data.put("occurrenceStart", occurrenceStart);
        data.put("teamRoster", teamRoster != null ? teamRoster : List.of());
        sessionRegistry.broadcastPush(targetUserIds, "ALARM_STATE_CHANGED", data);
    }

    @Override
    public void onPollChanged(
            String changeType, MeetingPoll poll, Long pollId, Long groupId, Set<Long> targetUserIds) {
        if (pollId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("changeType", changeType);
        data.put("pollId", pollId);
        data.put("groupId", groupId);
        if (poll != null) {
            data.put("poll", poll);
        }
        sessionRegistry.broadcastPush(targetUserIds, "POLL_CHANGED", data);
    }

    @Override
    public void onTaskChanged(
            String changeType, Task task, Long taskId, Long groupId, Long eventId, Set<Long> targetUserIds) {
        if (taskId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("changeType", changeType);
        data.put("taskId", taskId);
        if (groupId != null) {
            data.put("groupId", groupId);
        }
        if (eventId != null) {
            data.put("eventId", eventId);
        }
        if (task != null) {
            data.put("task", task);
        }
        sessionRegistry.broadcastPush(targetUserIds, "TASK_CHANGED", data);
    }

    @Override
    public void onTaskAlarmTriggered(TaskAlarmTriggerMessage alarm, Set<Long> targetUserIds) {
        if (alarm == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        sessionRegistry.broadcastPush(targetUserIds, "TASK_ALARM_TRIGGERED", toTaskAlarmTriggerPayload(alarm));
    }

    @Override
    public void onTaskAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
        if (firingId == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", "TASK");
        data.put("firingId", firingId);
        data.put("reason", reason);
        if (snoozeUntil != null) {
            data.put("snoozeUntil", snoozeUntil);
        }
        sessionRegistry.broadcastPush(targetUserIds, "TASK_ALARM_DISMISSED", data);
    }

    @Override
    public void onUserProfileUpdated(User user, Set<Long> targetUserIds) {
        if (user == null || user.getId() == null || targetUserIds == null || targetUserIds.isEmpty()) {
            return;
        }
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("id", user.getId());
        profile.put("username", user.getUsername());
        profile.put("fullName", user.getFullName());
        profile.put("avatarUrl", user.getAvatarUrl());
        sessionRegistry.broadcastPush(targetUserIds, "USER_PROFILE_UPDATED", Map.of("user", profile));
    }

    @Override
    public void onUserPreferencesUpdated(Long userId, UserPreferences preferences) {
        if (userId == null || preferences == null) {
            return;
        }
        sessionRegistry.sendPush(userId, "USER_PREFERENCES_UPDATED", Map.of("preferences", preferences));
    }

    public static Map<String, Object> toTaskAlarmTriggerPayload(TaskAlarmTriggerMessage alarm) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", "TASK");
        data.put("firingId", alarm.firingId());
        data.put("taskId", alarm.taskId());
        if (alarm.groupId() != null) {
            data.put("groupId", alarm.groupId());
        }
        if (alarm.groupName() != null) {
            data.put("groupName", alarm.groupName());
        }
        data.put("taskTitle", alarm.taskTitle());
        if (alarm.taskDescription() != null) {
            data.put("taskDescription", alarm.taskDescription());
        }
        if (alarm.priority() != null) {
            data.put("priority", alarm.priority().name());
        }
        if (alarm.dueAt() != null) {
            data.put("dueAt", alarm.dueAt());
        }
        data.put("remindBeforeMinutes", alarm.remindBeforeMinutes());
        data.put("triggerKind", alarm.triggerKind());
        data.put("triggerReason", alarm.triggerReason());
        if (alarm.pingedByFullName() != null) {
            data.put("pingedByFullName", alarm.pingedByFullName());
        }
        if (alarm.assigneeId() != null) {
            data.put("assigneeId", alarm.assigneeId());
        }
        if (alarm.assigneeFullName() != null) {
            data.put("assigneeFullName", alarm.assigneeFullName());
        }
        return data;
    }

    public static Map<String, Object> toAlarmTriggerPayload(AlarmTriggerMessage alarm) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("firingId", alarm.firingId());
        data.put("reminderId", alarm.reminderId());
        data.put("eventId", alarm.eventId());
        data.put("remindBeforeMinutes", alarm.remindBeforeMinutes());
        data.put("channel", alarm.channel());
        data.put("eventTitle", alarm.eventTitle());
        data.put("eventDescription", alarm.eventDescription());
        data.put("eventLocation", alarm.eventLocation());
        data.put("eventMeetingUrl", alarm.eventMeetingUrl());
        data.put("eventStartTime", alarm.occurrenceStart());
        data.put("eventEndTime", alarm.occurrenceEnd());
        data.put("occurrenceStart", alarm.occurrenceStart());
        data.put("occurrenceEnd", alarm.occurrenceEnd());
        data.put("groupId", alarm.groupId());
        data.put("groupName", alarm.groupName());
        if (alarm.eventCreatedBy() != null) {
            data.put("eventCreatedBy", alarm.eventCreatedBy());
        }
        data.put("triggerReason", alarm.triggerReason());
        if (alarm.pingedByFullName() != null) {
            data.put("pingedByFullName", alarm.pingedByFullName());
        }
        if (alarm.teamRoster() != null) {
            data.put("teamRoster", alarm.teamRoster());
        }
        return data;
    }
}
