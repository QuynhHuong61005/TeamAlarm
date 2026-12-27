package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.TaskAlarmDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.TaskReminderDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientStateCode;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskAlarmFiring;
import com.mycompany.teamalarm.model.TaskAlarmRecipientState;
import com.mycompany.teamalarm.model.TaskAlarmTriggerKind;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ Báo thức Công việc (Task Alarm):
 * - ACK đồng bộ tắt chuông mọi tab.
 * - Snooze 5/10/15 phút bền vững trong PostgreSQL.
 * - Hoàn thành ngay trên chuông (ACK + DONE + hủy nhắc thừa + supersede).
 * - Ping thúc với cooldown toàn cục 60 giây trên mỗi task_id.
 */
public class TaskAlarmService {

    private static final Set<Integer> ALLOWED_SNOOZE_MINUTES = Set.of(5, 10, 15);
    public static final long PING_COOLDOWN_SECONDS = 60L;

    public record PingResult(Long firingId, List<Long> pingedUserIds, long cooldownSeconds) {
    }

    private final DatabaseManager db;
    private final TaskAlarmDao taskAlarmDao;
    private final TaskDao taskDao;
    private final TaskReminderDao taskReminderDao;
    private final GroupDao groupDao;
    private final UserDao userDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;
    private final EmailSender emailSender;

    public TaskAlarmService(
            DatabaseManager db,
            TaskAlarmDao taskAlarmDao,
            TaskDao taskDao,
            TaskReminderDao taskReminderDao,
            GroupDao groupDao,
            UserDao userDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            EmailSender emailSender) {
        this.db = db;
        this.taskAlarmDao = taskAlarmDao;
        this.taskDao = taskDao;
        this.taskReminderDao = taskReminderDao;
        this.groupDao = groupDao;
        this.userDao = userDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
        this.emailSender = emailSender;
    }

    public void acknowledge(Long actorId, Long firingId) {
        if (firingId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu firingId");
        }
        try {
            db.inTransaction(conn -> {
                TaskAlarmFiring firing = taskAlarmDao.findFiringWithTask(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức công việc"));
                if (firing.getStatus() != AlarmFiringStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Phiên báo thức công việc không còn hiệu lực");
                }
                TaskAlarmRecipientState rec = taskAlarmDao.findRecipientStateForUpdate(conn, firingId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.FORBIDDEN, "Bạn không thuộc danh sách nhận báo thức này"));
                if (rec.getState() == AlarmRecipientStateCode.SUPERSEDED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Báo thức này đã bị thay thế");
                }
                if (rec.getState() != AlarmRecipientStateCode.ACKED) {
                    taskAlarmDao.markAcked(conn, firingId, actorId);
                }
                return null;
            });
            realtimePublisher.onTaskAlarmDismissed(firingId, "ACKED", null, Set.of(actorId));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xác nhận báo thức công việc", e);
        }
    }

    public OffsetDateTime snooze(Long actorId, Long firingId, int snoozeMinutes) {
        if (firingId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu firingId");
        }
        if (!ALLOWED_SNOOZE_MINUTES.contains(snoozeMinutes)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chỉ hỗ trợ báo lại 5, 10 hoặc 15 phút");
        }
        try {
            OffsetDateTime snoozeUntil = OffsetDateTime.now().plusMinutes(snoozeMinutes);
            db.inTransaction(conn -> {
                TaskAlarmFiring firing = taskAlarmDao.findFiringWithTask(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức công việc"));
                if (firing.getStatus() != AlarmFiringStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Phiên báo thức công việc không còn hiệu lực");
                }
                if (firing.getTaskStatus() != TaskStatus.TODO && firing.getTaskStatus() != TaskStatus.IN_PROGRESS) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Công việc này đã hoàn thành hoặc đã hủy");
                }
                TaskAlarmRecipientState rec = taskAlarmDao.findRecipientStateForUpdate(conn, firingId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.FORBIDDEN, "Bạn không thuộc danh sách nhận báo thức này"));
                if (rec.getState() == AlarmRecipientStateCode.SUPERSEDED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Báo thức này đã bị thay thế");
                }
                taskAlarmDao.markSnoozed(conn, firingId, actorId, snoozeMinutes, snoozeUntil);
                return null;
            });
            realtimePublisher.onTaskAlarmDismissed(firingId, "SNOOZED", snoozeUntil, Set.of(actorId));
            return snoozeUntil;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi báo lại công việc", e);
        }
    }

    public Task completeFromAlarm(Long actorId, Long firingId) {
        if (firingId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu firingId");
        }
        try {
            record Outcome(
                    Task task,
                    Set<Long> targetUserIds,
                    List<Notification> notifications,
                    Map<Long, Set<Long>> dismissedFirings) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                TaskAlarmFiring firing = taskAlarmDao.findFiringWithTask(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức công việc"));
                TaskAlarmRecipientState rec = taskAlarmDao.findRecipientStateForUpdate(conn, firingId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.FORBIDDEN, "Bạn không thuộc danh sách nhận báo thức này"));

                Task task = taskDao.findById(conn, firing.getTaskId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                if (rec.getState() != AlarmRecipientStateCode.ACKED) {
                    taskAlarmDao.markAcked(conn, firingId, actorId);
                }

                if (task.getStatus() == TaskStatus.DONE) {
                    Map<Long, Set<Long>> dis = taskAlarmDao.supersedeActiveFiringsForTask(conn, task.getId());
                    Set<Long> targets = task.isPersonal() ? Set.of(task.getCreatedBy())
                            : collectGroupMemberIds(conn, task.getGroupId());
                    return new Outcome(task, targets, List.of(), dis);
                }

                permissionGuard.requireCanUpdateTaskStatus(conn, task, actorId, TaskStatus.DONE);
                Task updated = taskDao.updateStatusWithOptimisticLock(
                        conn, task.getId(), task.getVersion(), TaskStatus.DONE,
                        OffsetDateTime.now(), actorId, actorId);
                taskReminderDao.cancelAllPendingForTask(conn, task.getId());
                Map<Long, Set<Long>> dis = taskAlarmDao.supersedeActiveFiringsForTask(conn, task.getId());

                Set<Long> targets = task.isPersonal() ? Set.of(task.getCreatedBy())
                        : collectGroupMemberIds(conn, task.getGroupId());
                List<Notification> notifs = new ArrayList<>();
                if (!task.isPersonal()) {
                    for (Long uid : targets) {
                        if (!uid.equals(actorId)) {
                            notifs.add(notificationDao.insert(conn, new Notification(
                                    uid, task.getEventId(), null, task.getId(),
                                    NotificationType.TASK_COMPLETED,
                                    "Công việc đã hoàn thành",
                                    String.format("Công việc \"%s\" vừa được hoàn thành từ báo thức.", updated.getTitle()))));
                        }
                    }
                }
                updated.setChecklistItems(taskDao.findChecklistByTaskId(conn, task.getId()));
                updated.setReminders(taskReminderDao.findByTaskId(conn, task.getId()));
                return new Outcome(updated, targets, notifs, dis);
            });

            realtimePublisher.onTaskAlarmDismissed(firingId, "COMPLETED", null, Set.of(actorId));
            for (var e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), "COMPLETED", null, e.getValue());
            }
            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onTaskChanged(
                    "STATUS_CHANGED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return outcome.task();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi hoàn thành công việc từ báo thức", e);
        }
    }

    public PingResult pingTask(Long actorId, Long taskId) {
        if (taskId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu taskId");
        }
        try {
            record Outcome(
                    Long firingId,
                    List<Long> recipientIds,
                    RealtimePublisher.TaskAlarmTriggerMessage msg,
                    List<Notification> notifications,
                    List<User> emailUsers,
                    Task task,
                    User sender) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanPingTask(conn, task, actorId);

                if (task.getStatus() != TaskStatus.TODO && task.getStatus() != TaskStatus.IN_PROGRESS) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chỉ được Ping thúc công việc đang mở");
                }

                // Cooldown 60 giây toàn cục trên task_id (không thể bypass bằng cách tạo firing mới)
                OffsetDateTime lastPing = taskAlarmDao.findLastPingedAtForTask(conn, taskId).orElse(null);
                if (lastPing != null) {
                    long elapsed = Duration.between(lastPing, OffsetDateTime.now()).getSeconds();
                    if (elapsed < PING_COOLDOWN_SECONDS) {
                        long remain = Math.max(1L, PING_COOLDOWN_SECONDS - elapsed);
                        throw new ServiceException(
                                ErrorCode.RATE_LIMITED,
                                "Vui lòng chờ " + remain + " giây trước khi Ping thúc lại công việc này.",
                                Map.of("retryAfterSeconds", remain));
                    }
                }

                List<Long> recipients = resolvePingRecipients(conn, task, actorId);
                if (recipients.isEmpty()) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không có người nhận phù hợp để Ping thúc");
                }

                // Supersede firing cũ và tạo firing PING mới cho lượt thúc này
                taskAlarmDao.supersedeActiveFiringsForTask(conn, taskId);
                TaskAlarmFiring newFiring = new TaskAlarmFiring();
                newFiring.setTaskId(taskId);
                newFiring.setTriggerKind(TaskAlarmTriggerKind.PING);
                newFiring.setDueAtSnapshot(task.getDueAt());
                newFiring.setRemindBeforeMinutes(0);
                newFiring.setStatus(AlarmFiringStatus.ACTIVE);
                TaskAlarmFiring saved = taskAlarmDao.insertFiring(conn, newFiring);
                taskAlarmDao.insertRecipientsBatch(conn, saved.getId(), recipients);
                taskAlarmDao.recordPing(conn, saved.getId(), recipients, actorId);

                User sender = userDao.findById(conn, actorId).orElseThrow();
                String senderName = sender.getFullName() != null ? sender.getFullName() : sender.getUsername();

                List<Notification> notifs = new ArrayList<>();
                List<User> emailUsers = new ArrayList<>();
                for (Long uid : recipients) {
                    notifs.add(notificationDao.insert(conn, new Notification(
                            uid, task.getEventId(), null, task.getId(),
                            NotificationType.TASK_PING,
                            "Nhắc tiến độ: " + task.getTitle(),
                            senderName + " vừa thúc tiến độ công việc \"" + task.getTitle() + "\".")));
                    userDao.findById(conn, uid).ifPresent(emailUsers::add);
                }

                RealtimePublisher.TaskAlarmTriggerMessage msg = new RealtimePublisher.TaskAlarmTriggerMessage(
                        saved.getId(),
                        task.getId(),
                        task.getGroupId(),
                        task.getGroupName(),
                        task.getTitle(),
                        task.getDescription(),
                        task.getPriority(),
                        task.getDueAt(),
                        0,
                        TaskAlarmTriggerKind.PING.name(),
                        "PING",
                        senderName,
                        task.getAssigneeId(),
                        task.getAssigneeFullName());
                return new Outcome(saved.getId(), recipients, msg, notifs, emailUsers, task, sender);
            });

            Set<Long> recSet = new LinkedHashSet<>(outcome.recipientIds());
            realtimePublisher.onNotificationsCreated(outcome.notifications());
            realtimePublisher.onTaskAlarmTriggered(outcome.msg(), recSet);
            if (emailSender != null) {
                for (User u : outcome.emailUsers()) {
                    emailSender.sendTaskPingAsync(outcome.task(), outcome.sender(), u);
                }
            }
            return new PingResult(outcome.firingId(), outcome.recipientIds(), PING_COOLDOWN_SECONDS);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi Ping thúc công việc", e);
        }
    }

    public List<RealtimePublisher.TaskAlarmTriggerMessage> getCatchUpAlarmsForUser(Long userId) {
        try (Connection conn = db.getConnection()) {
            List<TaskAlarmFiring> pending = taskAlarmDao.findPendingCatchUpForUser(conn, userId);
            return pending.stream()
                    .map(f -> new RealtimePublisher.TaskAlarmTriggerMessage(
                            f.getId(),
                            f.getTaskId(),
                            f.getGroupId(),
                            f.getGroupName(),
                            f.getTaskTitle(),
                            f.getTaskDescription(),
                            f.getTaskPriority(),
                            f.getTaskDueAt(),
                            f.getRemindBeforeMinutes(),
                            f.getTriggerKind().name(),
                            "CATCH_UP",
                            null,
                            f.getAssigneeId(),
                            f.getAssigneeFullName()))
                    .toList();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi phục hồi báo thức công việc", e);
        }
    }

    private List<Long> resolvePingRecipients(Connection conn, Task task, Long senderId) throws SQLException {
        if (task.getAssigneeId() != null) {
            if (task.getAssigneeId().equals(senderId)) {
                return List.of();
            }
            return List.of(task.getAssigneeId());
        }
        Set<Long> targets = new LinkedHashSet<>();
        if (task.getCreatedBy() != null && !task.getCreatedBy().equals(senderId)) {
            targets.add(task.getCreatedBy());
        }
        for (GroupMember m : groupDao.findMembers(conn, task.getGroupId())) {
            if ((m.getRoleCode() == GroupRoleCode.OWNER || m.getRoleCode() == GroupRoleCode.ADMIN)
                    && !m.getUserId().equals(senderId)) {
                targets.add(m.getUserId());
            }
        }
        return new ArrayList<>(targets);
    }

    private Set<Long> collectGroupMemberIds(Connection conn, Long groupId) throws SQLException {
        return groupDao.findMembers(conn, groupId).stream()
                .map(GroupMember::getUserId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
