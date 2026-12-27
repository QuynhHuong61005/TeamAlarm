package com.mycompany.teamalarm.realtime;

import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserPreferences;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

/**
 * Cổng phát sự kiện realtime cho tầng Service (tách biệt hoàn toàn khỏi thư viện WebSocket).
 * Tầng Service CHỈ gọi các phương thức này SAU KHI Transaction CSDL đã commit thành công,
 * đảm bảo không bao giờ phát thông báo "ma" khi có lỗi rollback.
 */
public interface RealtimePublisher {

    record AlarmTriggerMessage(
            Long firingId,
            Long reminderId,
            Long eventId,
            int remindBeforeMinutes,
            String channel,
            String eventTitle,
            String eventDescription,
            String eventLocation,
            String eventMeetingUrl,
            OffsetDateTime occurrenceStart,
            OffsetDateTime occurrenceEnd,
            Long groupId,
            String groupName,
            Long eventCreatedBy,
            String triggerReason,
            String pingedByFullName,
            List<AlarmRecipientState> teamRoster) {
        public AlarmTriggerMessage(
                Long firingId,
                Long reminderId,
                Long eventId,
                int remindBeforeMinutes,
                String channel,
                String eventTitle,
                String eventDescription,
                String eventLocation,
                OffsetDateTime occurrenceStart,
                OffsetDateTime occurrenceEnd,
                Long groupId,
                String groupName,
                Long eventCreatedBy,
                String triggerReason,
                String pingedByFullName,
                List<AlarmRecipientState> teamRoster) {
            this(firingId, reminderId, eventId, remindBeforeMinutes, channel, eventTitle, eventDescription,
                    eventLocation, null, occurrenceStart, occurrenceEnd, groupId, groupName, eventCreatedBy,
                    triggerReason, pingedByFullName, teamRoster);
        }

        public AlarmTriggerMessage(
                Long firingId,
                Long reminderId,
                Long eventId,
                int remindBeforeMinutes,
                String channel,
                String eventTitle,
                String eventDescription,
                String eventLocation,
                OffsetDateTime occurrenceStart,
                OffsetDateTime occurrenceEnd,
                Long groupId,
                String groupName,
                String triggerReason,
                String pingedByFullName,
                List<AlarmRecipientState> teamRoster) {
            this(firingId, reminderId, eventId, remindBeforeMinutes, channel, eventTitle, eventDescription,
                    eventLocation, null, occurrenceStart, occurrenceEnd, groupId, groupName, null,
                    triggerReason, pingedByFullName, teamRoster);
        }
    }

    void onNotificationsCreated(List<Notification> notifications);

    void onEventChanged(String changeType, Event event, Set<Long> targetUserIds);

    void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds);

    default void onReminderTriggered(EventReminder reminder, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onAlarmTriggered(AlarmTriggerMessage alarm, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onAlarmStateChanged(
            Long firingId,
            Long eventId,
            OffsetDateTime occurrenceStart,
            List<AlarmRecipientState> teamRoster,
            Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onPollChanged(
            String changeType, MeetingPoll poll, Long pollId, Long groupId, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    record TaskAlarmTriggerMessage(
            Long firingId,
            Long taskId,
            Long groupId,
            String groupName,
            String taskTitle,
            String taskDescription,
            TaskPriority priority,
            OffsetDateTime dueAt,
            int remindBeforeMinutes,
            String triggerKind,
            String triggerReason,
            String pingedByFullName,
            Long assigneeId,
            String assigneeFullName) {
    }

    default void onTaskChanged(
            String changeType, Task task, Long taskId, Long groupId, Long eventId, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onTaskAlarmTriggered(TaskAlarmTriggerMessage alarm, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onTaskAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onUserProfileUpdated(User user, Set<Long> targetUserIds) {
        // Mặc định không làm gì
    }

    default void onUserPreferencesUpdated(Long userId, UserPreferences preferences) {
        // Mặc định không làm gì
    }
}
