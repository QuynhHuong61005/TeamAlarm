package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.OptimisticLockException;
import com.mycompany.teamalarm.dao.TaskAlarmDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.TaskReminderDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskChecklistItem;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ quản lý Công việc (Tasks), Action Items gắn sự kiện, Sub-checklist & Time-blocking.
 */
public class TaskService {

    public static final int MAX_REMINDERS = 5;
    public static final int MAX_REMIND_BEFORE_MINUTES = 43_200;
    public static final int MAX_TITLE_LENGTH = 150;
    public static final int MAX_CHECKLIST_TITLE_LENGTH = 200;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<TaskReminderDao.ReminderSlot> DEFAULT_REMINDERS =
            List.of(new TaskReminderDao.ReminderSlot(30, ReminderChannel.WEBSOCKET));

    public record CreateTaskRequest(
            Long groupId,
            Long eventId,
            Long assigneeId,
            String title,
            String description,
            TaskPriority priority,
            OffsetDateTime dueAt,
            List<TaskReminderDao.ReminderSlot> reminders,
            List<String> checklistTitles) {
    }

    public record UpdateTaskRequest(
            Long taskId,
            long expectedVersion,
            String title,
            String description,
            boolean descriptionProvided,
            TaskPriority priority,
            TaskStatus status,
            Long assigneeId,
            boolean clearAssignee,
            OffsetDateTime dueAt,
            boolean clearDueAt,
            List<TaskReminderDao.ReminderSlot> reminders,
            boolean remindersProvided) {
    }

    public record ChecklistUpdateResult(TaskChecklistItem item, boolean allCompleted, Long taskId, Long taskVersion) {
    }

    public record TimeblockRequest(
            Long taskId,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            String scope,
            String title,
            String color,
            List<EventReminderDao.ReminderSlot> reminders) {
    }

    public record TimeblockResult(Task task, Event event) {
    }

    private final DatabaseManager db;
    private final TaskDao taskDao;
    private final TaskReminderDao taskReminderDao;
    private final TaskAlarmDao taskAlarmDao;
    private final EventDao eventDao;
    private final EventParticipantDao participantDao;
    private final EventReminderDao eventReminderDao;
    private final GroupDao groupDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;

    public TaskService(
            DatabaseManager db,
            TaskDao taskDao,
            TaskReminderDao taskReminderDao,
            TaskAlarmDao taskAlarmDao,
            EventDao eventDao,
            EventParticipantDao participantDao,
            EventReminderDao eventReminderDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher) {
        this.db = db;
        this.taskDao = taskDao;
        this.taskReminderDao = taskReminderDao;
        this.taskAlarmDao = taskAlarmDao;
        this.eventDao = eventDao;
        this.participantDao = participantDao;
        this.eventReminderDao = eventReminderDao;
        this.groupDao = groupDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
    }

    public List<Task> listTasks(Long actorId, TaskDao.TaskFilter filter) {
        try (Connection conn = db.getConnection()) {
            if (filter != null && filter.groupId() != null) {
                permissionGuard.requireGroupMember(conn, filter.groupId(), actorId);
            }
            if (filter != null && filter.eventId() != null) {
                Event ev = eventDao.findById(conn, filter.eventId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                permissionGuard.requireCanViewEvent(conn, ev, actorId);
            }
            return taskDao.findTasksForUser(conn, actorId, filter);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải danh sách công việc", e);
        }
    }

    public int countBadgeForUser(Long actorId, OffsetDateTime dayEnd) {
        OffsetDateTime effectiveEnd = dayEnd != null
                ? dayEnd
                : LocalDate.now(VN_ZONE).plusDays(1).atStartOfDay(VN_ZONE).toOffsetDateTime().minusNanos(1_000_000);
        try (Connection conn = db.getConnection()) {
            return taskDao.countBadgeForUser(conn, actorId, effectiveEnd);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đếm badge công việc", e);
        }
    }

    public Task getTaskDetail(Long actorId, Long taskId) {
        try (Connection conn = db.getConnection()) {
            Task task = taskDao.findById(conn, taskId, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
            permissionGuard.requireCanViewTask(conn, task, actorId);
            task.setChecklistItems(taskDao.findChecklistByTaskId(conn, taskId));
            task.setReminders(taskReminderDao.findByTaskId(conn, taskId));
            return task;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải chi tiết công việc", e);
        }
    }

    public Task createTask(Long actorId, CreateTaskRequest req) {
        String title = validateTitle(req.title());
        List<TaskReminderDao.ReminderSlot> validatedReminders = validateReminders(req.reminders(), req.dueAt());

        try {
            record Outcome(Task task, Set<Long> targetUserIds, List<Notification> notifications) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Long groupId = req.groupId();
                Long eventId = req.eventId();
                if (eventId != null) {
                    Event ev = eventDao.findById(conn, eventId, actorId)
                            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện gốc"));
                    permissionGuard.requireCanViewEvent(conn, ev, actorId);
                    if (ev.isPersonal()) {
                        if (groupId != null) {
                            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                    "Action item gắn vào sự kiện cá nhân phải là công việc cá nhân");
                        }
                        if (!ev.getCreatedBy().equals(actorId)) {
                            throw new ServiceException(ErrorCode.FORBIDDEN, "Không thể gắn công việc vào sự kiện cá nhân của người khác");
                        }
                    } else {
                        if (groupId == null) {
                            groupId = ev.getGroupId();
                        } else if (!groupId.equals(ev.getGroupId())) {
                            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                    "Action item phải thuộc cùng nhóm với sự kiện gốc");
                        }
                    }
                }

                Long assigneeId;
                Set<Long> targetIds = new LinkedHashSet<>();
                if (groupId == null) {
                    assigneeId = actorId;
                    targetIds.add(actorId);
                } else {
                    permissionGuard.requireCanCreateGroupTask(conn, groupId, actorId);
                    assigneeId = req.assigneeId();
                    if (assigneeId != null) {
                        groupDao.findMember(conn, groupId, assigneeId)
                                .orElseThrow(() -> new ServiceException(ErrorCode.VALIDATION_ERROR,
                                        "Người phụ trách phải là thành viên của nhóm"));
                    }
                    targetIds.addAll(collectGroupMemberIds(conn, groupId));
                }

                Task task = new Task();
                task.setGroupId(groupId);
                task.setEventId(eventId);
                task.setCreatedBy(actorId);
                task.setAssigneeId(assigneeId);
                task.setTitle(title);
                task.setDescription(trimToNull(req.description()));
                task.setPriority(req.priority() != null ? req.priority() : TaskPriority.MEDIUM);
                task.setStatus(TaskStatus.TODO);
                task.setDueAt(req.dueAt());

                Task saved = taskDao.insert(conn, task);

                if (req.dueAt() != null) {
                    List<TaskReminderDao.ReminderSlot> slots =
                            (validatedReminders != null) ? validatedReminders : DEFAULT_REMINDERS;
                    taskReminderDao.replaceRemindersForTask(conn, saved.getId(), req.dueAt(), slots);
                }

                if (req.checklistTitles() != null && !req.checklistTitles().isEmpty()) {
                    int order = 0;
                    for (String itemTitle : req.checklistTitles()) {
                        String clean = trimToNull(itemTitle);
                        if (clean != null) {
                            taskDao.insertChecklistItem(conn, saved.getId(),
                                    truncate(clean, MAX_CHECKLIST_TITLE_LENGTH), order++);
                        }
                    }
                }

                List<Notification> notifs = new ArrayList<>();
                if (groupId != null && assigneeId != null && !assigneeId.equals(actorId)) {
                    notifs.add(notificationDao.insert(conn, new Notification(
                            assigneeId, eventId, null, saved.getId(),
                            NotificationType.TASK_ASSIGNED,
                            "Bạn được giao việc mới",
                            String.format("Công việc \"%s\" đã được giao cho bạn.", saved.getTitle()))));
                }

                Task hydrated = loadTaskFull(conn, saved.getId(), actorId);
                return new Outcome(hydrated, targetIds, notifs);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onTaskChanged(
                    "CREATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return outcome.task();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo công việc", e);
        }
    }

    public Task updateTask(Long actorId, UpdateTaskRequest req) {
        if (req.taskId() == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã công việc (taskId)");
        }
        try {
            record Outcome(
                    Task task,
                    Set<Long> targetUserIds,
                    List<Notification> notifications,
                    Map<Long, Set<Long>> dismissedFirings,
                    Event unlinkedEvent) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task existing = taskDao.findById(conn, req.taskId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanEditTask(conn, existing, actorId);

                String nextTitle = req.title() != null ? validateTitle(req.title()) : existing.getTitle();
                String nextDesc = req.descriptionProvided() ? trimToNull(req.description()) : existing.getDescription();
                TaskPriority nextPriority = req.priority() != null ? req.priority() : existing.getPriority();
                TaskStatus nextStatus = req.status() != null ? req.status() : existing.getStatus();

                OffsetDateTime nextDueAt = req.clearDueAt()
                        ? null
                        : (req.dueAt() != null ? req.dueAt() : existing.getDueAt());

                Long nextAssigneeId = existing.getAssigneeId();
                if (!existing.isPersonal()) {
                    if (req.clearAssignee()) {
                        nextAssigneeId = null;
                    } else if (req.assigneeId() != null) {
                        groupDao.findMember(conn, existing.getGroupId(), req.assigneeId())
                                .orElseThrow(() -> new ServiceException(ErrorCode.VALIDATION_ERROR,
                                        "Người phụ trách phải là thành viên của nhóm"));
                        nextAssigneeId = req.assigneeId();
                    }
                }

                boolean assigneeChanged = !java.util.Objects.equals(existing.getAssigneeId(), nextAssigneeId);
                boolean dueChanged = !java.util.Objects.equals(existing.getDueAt(), nextDueAt);
                boolean statusChanged = existing.getStatus() != nextStatus;
                boolean closedNow = (nextStatus == TaskStatus.DONE || nextStatus == TaskStatus.CANCELLED);
                boolean reopenedNow = (existing.getStatus() == TaskStatus.DONE || existing.getStatus() == TaskStatus.CANCELLED)
                        && (nextStatus == TaskStatus.TODO || nextStatus == TaskStatus.IN_PROGRESS);

                OffsetDateTime nextCompletedAt = existing.getCompletedAt();
                Long nextCompletedBy = existing.getCompletedBy();
                if (nextStatus == TaskStatus.DONE && existing.getStatus() != TaskStatus.DONE) {
                    nextCompletedAt = OffsetDateTime.now();
                    nextCompletedBy = actorId;
                } else if (nextStatus != TaskStatus.DONE) {
                    nextCompletedAt = null;
                    nextCompletedBy = null;
                }

                OffsetDateTime nextOverdueNotifiedAt = existing.getOverdueNotifiedAt();
                if (nextDueAt == null || (dueChanged && nextDueAt.isAfter(OffsetDateTime.now()))) {
                    nextOverdueNotifiedAt = null;
                } else if (reopenedNow && nextDueAt.isAfter(OffsetDateTime.now())) {
                    nextOverdueNotifiedAt = null;
                }

                Long nextScheduledEventId = existing.getScheduledEventId();
                Event unlinkedEv = null;
                if (assigneeChanged && existing.getAssigneeId() != null && nextScheduledEventId != null) {
                    Event se = eventDao.findById(conn, nextScheduledEventId, existing.getAssigneeId()).orElse(null);
                    if (se != null && se.isPersonal() && se.getCreatedBy().equals(existing.getAssigneeId())) {
                        nextScheduledEventId = null;
                        unlinkedEv = se;
                    }
                }

                Task updated = taskDao.updateWithOptimisticLock(
                        conn,
                        existing.getId(),
                        req.expectedVersion(),
                        nextTitle,
                        nextDesc,
                        nextPriority,
                        nextStatus,
                        nextAssigneeId,
                        nextDueAt,
                        nextCompletedAt,
                        nextCompletedBy,
                        nextOverdueNotifiedAt,
                        nextScheduledEventId,
                        actorId);

                Map<Long, Set<Long>> dismissed = new LinkedHashMap<>();
                if (closedNow || dueChanged || assigneeChanged || reopenedNow) {
                    dismissed.putAll(taskAlarmDao.supersedeActiveFiringsForTask(conn, existing.getId()));
                }

                if (closedNow) {
                    taskReminderDao.cancelAllPendingForTask(conn, existing.getId());
                } else if (req.remindersProvided()) {
                    List<TaskReminderDao.ReminderSlot> slots = validateReminders(req.reminders(), nextDueAt);
                    taskReminderDao.replaceRemindersForTask(conn, existing.getId(), nextDueAt,
                            slots != null ? slots : List.of());
                } else if (dueChanged || reopenedNow) {
                    taskReminderDao.recalculateForDueAt(conn, existing.getId(), nextDueAt);
                }

                Set<Long> targetIds = resolveTargetUsers(conn, existing);
                List<Notification> notifs = new ArrayList<>();
                if (!existing.isPersonal()) {
                    if (assigneeChanged && nextAssigneeId != null && !nextAssigneeId.equals(actorId)) {
                        notifs.add(notificationDao.insert(conn, new Notification(
                                nextAssigneeId, existing.getEventId(), null, existing.getId(),
                                NotificationType.TASK_ASSIGNED,
                                "Bạn được giao công việc",
                                String.format("Công việc \"%s\" đã được chuyển giao cho bạn.", updated.getTitle()))));
                    }
                    if (statusChanged && nextStatus == TaskStatus.DONE) {
                        for (Long uid : targetIds) {
                            if (!uid.equals(actorId)) {
                                notifs.add(notificationDao.insert(conn, new Notification(
                                        uid, existing.getEventId(), null, existing.getId(),
                                        NotificationType.TASK_COMPLETED,
                                        "Công việc đã hoàn thành",
                                        String.format("Công việc \"%s\" vừa được đánh dấu hoàn thành.", updated.getTitle()))));
                            }
                        }
                    }
                }

                Task hydrated = loadTaskFull(conn, updated.getId(), actorId);
                return new Outcome(hydrated, targetIds, notifs, dismissed, unlinkedEv);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            for (var e : outcome.dismissedFirings().entrySet()) {
                String reason = outcome.task().getStatus() == TaskStatus.DONE ? "COMPLETED" : "SUPERSEDED";
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), reason, null, e.getValue());
            }
            if (outcome.unlinkedEvent() != null) {
                realtimePublisher.onEventChanged("UPDATED", outcome.unlinkedEvent(),
                        Set.of(outcome.unlinkedEvent().getCreatedBy()));
            }
            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return outcome.task();
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật công việc", e);
        }
    }

    public Task updateStatus(Long actorId, Long taskId, long expectedVersion, TaskStatus nextStatus) {
        if (taskId == null || nextStatus == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu taskId hoặc trạng thái mới");
        }
        try {
            record Outcome(
                    Task task,
                    Set<Long> targetUserIds,
                    List<Notification> notifications,
                    Map<Long, Set<Long>> dismissedFirings,
                    Event linkedTimeblockEvent) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task existing = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanUpdateTaskStatus(conn, existing, actorId, nextStatus);

                boolean closedNow = nextStatus == TaskStatus.DONE || nextStatus == TaskStatus.CANCELLED;
                boolean reopenedNow = (existing.getStatus() == TaskStatus.DONE || existing.getStatus() == TaskStatus.CANCELLED)
                        && (nextStatus == TaskStatus.TODO || nextStatus == TaskStatus.IN_PROGRESS);

                OffsetDateTime completedAt = nextStatus == TaskStatus.DONE
                        ? (existing.getStatus() == TaskStatus.DONE ? existing.getCompletedAt() : OffsetDateTime.now())
                        : null;
                Long completedBy = nextStatus == TaskStatus.DONE
                        ? (existing.getStatus() == TaskStatus.DONE ? existing.getCompletedBy() : actorId)
                        : null;

                Task updated = taskDao.updateStatusWithOptimisticLock(
                        conn, taskId, expectedVersion, nextStatus, completedAt, completedBy, actorId);

                Map<Long, Set<Long>> dismissed = new LinkedHashMap<>();
                if (closedNow || reopenedNow) {
                    dismissed.putAll(taskAlarmDao.supersedeActiveFiringsForTask(conn, taskId));
                }
                if (closedNow) {
                    taskReminderDao.cancelAllPendingForTask(conn, taskId);
                } else if (reopenedNow && updated.getDueAt() != null) {
                    taskReminderDao.recalculateForDueAt(conn, taskId, updated.getDueAt());
                }

                Set<Long> targetIds = resolveTargetUsers(conn, existing);
                List<Notification> notifs = new ArrayList<>();
                if (!existing.isPersonal() && nextStatus == TaskStatus.DONE && existing.getStatus() != TaskStatus.DONE) {
                    for (Long uid : targetIds) {
                        if (!uid.equals(actorId)) {
                            notifs.add(notificationDao.insert(conn, new Notification(
                                    uid, existing.getEventId(), null, existing.getId(),
                                    NotificationType.TASK_COMPLETED,
                                    "Công việc đã hoàn thành",
                                    String.format("Công việc \"%s\" vừa được đánh dấu hoàn thành.", updated.getTitle()))));
                        }
                    }
                }

                Event tbEvent = null;
                if (updated.getScheduledEventId() != null) {
                    tbEvent = eventDao.findById(conn, updated.getScheduledEventId(), actorId).orElse(null);
                }

                Task hydrated = loadTaskFull(conn, taskId, actorId);
                return new Outcome(hydrated, targetIds, notifs, dismissed, tbEvent);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            for (var e : outcome.dismissedFirings().entrySet()) {
                String reason = nextStatus == TaskStatus.DONE ? "COMPLETED" : "SUPERSEDED";
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), reason, null, e.getValue());
            }
            if (outcome.linkedTimeblockEvent() != null) {
                Event ev = outcome.linkedTimeblockEvent();
                Set<Long> evTargets = ev.isPersonal() ? Set.of(ev.getCreatedBy()) : outcome.targetUserIds();
                realtimePublisher.onEventChanged("UPDATED", ev, evTargets);
            }
            realtimePublisher.onTaskChanged(
                    "STATUS_CHANGED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return outcome.task();
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật trạng thái công việc", e);
        }
    }

    public Task claimTask(Long actorId, Long taskId, long expectedVersion) {
        if (taskId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu taskId");
        }
        try {
            record Outcome(Task task, Set<Long> targetUserIds, Map<Long, Set<Long>> dismissedFirings) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task existing = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanClaimTask(conn, existing, actorId);

                Task claimed = taskDao.claimWithOptimisticLock(conn, taskId, expectedVersion, actorId);
                if (claimed == null) {
                    throw new ServiceException(ErrorCode.VERSION_CONFLICT,
                            "Công việc đã có người khác nhận hoặc vừa thay đổi");
                }
                Map<Long, Set<Long>> dismissed = taskAlarmDao.supersedeActiveFiringsForTask(conn, taskId);
                Set<Long> targetIds = resolveTargetUsers(conn, existing);
                return new Outcome(loadTaskFull(conn, taskId, actorId), targetIds, dismissed);
            });

            for (var e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), "SUPERSEDED", null, e.getValue());
            }
            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return outcome.task();
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi nhận công việc", e);
        }
    }

    public void deleteTask(Long actorId, Long taskId) {
        if (taskId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu taskId");
        }
        try {
            record Outcome(Task deleted, Set<Long> targetUserIds, Map<Long, Set<Long>> dismissedFirings) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task existing = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanDeleteTask(conn, existing, actorId);
                Set<Long> targetIds = resolveTargetUsers(conn, existing);
                Map<Long, Set<Long>> dismissed = taskAlarmDao.supersedeActiveFiringsForTask(conn, taskId);
                taskDao.deleteById(conn, taskId);
                return new Outcome(existing, targetIds, dismissed);
            });

            for (var e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), "SUPERSEDED", null, e.getValue());
            }
            realtimePublisher.onTaskChanged(
                    "DELETED", null, outcome.deleted().getId(),
                    outcome.deleted().getGroupId(), outcome.deleted().getEventId(), outcome.targetUserIds());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa công việc", e);
        }
    }

    public Map<String, Object> addChecklistItem(Long actorId, Long taskId, String rawTitle) {
        String title = trimToNull(rawTitle);
        if (title == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề việc con không được để trống");
        }
        if (title.length() > MAX_CHECKLIST_TITLE_LENGTH) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề việc con tối đa 200 ký tự");
        }
        try {
            record Outcome(TaskChecklistItem item, Task task, Set<Long> targetUserIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanEditTaskChecklist(conn, task, actorId);
                int order = taskDao.nextChecklistSortOrder(conn, taskId);
                TaskChecklistItem item = taskDao.insertChecklistItem(conn, taskId, title, order);
                Task updated = loadTaskFull(conn, taskId, actorId);
                return new Outcome(item, updated, resolveTargetUsers(conn, task));
            });

            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("item", outcome.item());
            out.put("taskVersion", outcome.task().getVersion());
            return out;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi thêm việc con", e);
        }
    }

    public ChecklistUpdateResult updateChecklistItem(
            Long actorId,
            Long taskId,
            Long itemId,
            String rawTitle,
            Boolean completed,
            Integer sortOrder) {
        try {
            record Outcome(TaskChecklistItem item, boolean allCompleted, Task task, Set<Long> targetUserIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                TaskChecklistItem existing = taskDao.findChecklistItem(conn, taskId, itemId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy việc con"));

                boolean editingMeta = (rawTitle != null && !rawTitle.trim().equals(existing.getTitle()))
                        || (sortOrder != null && sortOrder != existing.getSortOrder());
                if (editingMeta) {
                    permissionGuard.requireCanEditTaskChecklist(conn, task, actorId);
                } else {
                    permissionGuard.requireCanToggleTaskChecklist(conn, task, actorId);
                }

                String nextTitle = existing.getTitle();
                if (rawTitle != null) {
                    String trimmed = trimToNull(rawTitle);
                    if (trimmed == null) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề việc con không được để trống");
                    }
                    if (trimmed.length() > MAX_CHECKLIST_TITLE_LENGTH) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề việc con tối đa 200 ký tự");
                    }
                    nextTitle = trimmed;
                }
                boolean nextCompleted = completed != null ? completed : existing.isCompleted();
                int nextOrder = sortOrder != null ? sortOrder : existing.getSortOrder();
                Long completedBy = nextCompleted
                        ? (existing.isCompleted() ? existing.getCompletedBy() : actorId)
                        : null;
                OffsetDateTime completedAt = nextCompleted
                        ? (existing.isCompleted() ? existing.getCompletedAt() : OffsetDateTime.now())
                        : null;

                TaskChecklistItem updatedItem = taskDao.updateChecklistItem(
                        conn, itemId, nextTitle, nextCompleted, nextOrder, completedBy, completedAt);
                boolean allDone = taskDao.areAllChecklistItemsCompleted(conn, taskId);
                Task hydrated = loadTaskFull(conn, taskId, actorId);
                return new Outcome(updatedItem, allDone, hydrated, resolveTargetUsers(conn, task));
            });

            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
            return new ChecklistUpdateResult(
                    outcome.item(), outcome.allCompleted(), outcome.task().getId(), outcome.task().getVersion());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật việc con", e);
        }
    }

    public void deleteChecklistItem(Long actorId, Long taskId, Long itemId) {
        try {
            record Outcome(Task task, Set<Long> targetUserIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanEditTaskChecklist(conn, task, actorId);
                if (!taskDao.deleteChecklistItem(conn, taskId, itemId)) {
                    throw new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy việc con");
                }
                Task hydrated = loadTaskFull(conn, taskId, actorId);
                return new Outcome(hydrated, resolveTargetUsers(conn, task));
            });

            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.targetUserIds());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa việc con", e);
        }
    }

    public TimeblockResult createTimeblock(Long actorId, TimeblockRequest req) {
        if (req.taskId() == null || req.startTime() == null || req.endTime() == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin khung giờ làm việc");
        }
        if (!req.endTime().isAfter(req.startTime())) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Giờ kết thúc phải sau giờ bắt đầu");
        }
        try {
            record Outcome(Task task, Event event, Set<Long> taskTargets, Set<Long> eventTargets) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, req.taskId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanTimeblockTask(conn, task, actorId);

                if (task.getStatus() == TaskStatus.DONE || task.getStatus() == TaskStatus.CANCELLED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể lên khung giờ cho công việc đã hoàn thành hoặc đã hủy");
                }
                if (task.getScheduledEventId() != null) {
                    Event existingTb = eventDao.findById(conn, task.getScheduledEventId(), actorId).orElse(null);
                    if (existingTb != null && existingTb.getStatus() != EventStatus.CANCELLED) {
                        throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Công việc này đã có khung giờ làm việc trên lịch");
                    }
                }

                boolean groupScope = "GROUP".equalsIgnoreCase(req.scope()) && !task.isPersonal();
                Long evGroupId = null;
                if (groupScope) {
                    GroupMember member = permissionGuard.requireGroupMember(conn, task.getGroupId(), actorId);
                    permissionGuard.requireCanCreateGroupEvent(member);
                    evGroupId = task.getGroupId();
                }

                String evTitle = trimToNull(req.title());
                if (evTitle == null) {
                    evTitle = truncate("[Task] " + task.getTitle(), MAX_TITLE_LENGTH);
                }
                String color = trimToNull(req.color());
                if (color == null) {
                    color = priorityColor(task.getPriority());
                }

                Event newEv = new Event();
                newEv.setGroupId(evGroupId);
                newEv.setCreatedBy(actorId);
                newEv.setTitle(evTitle);
                newEv.setDescription(task.getDescription());
                newEv.setColor(color);
                newEv.setStartTime(req.startTime());
                newEv.setEndTime(req.endTime());
                newEv.setStatus(EventStatus.SCHEDULED);

                Event savedEv = eventDao.insert(conn, newEv);

                Set<Long> evTargets = new LinkedHashSet<>();
                if (evGroupId == null) {
                    participantDao.upsertParticipant(conn, savedEv.getId(), actorId, RsvpStatus.ACCEPTED);
                    evTargets.add(actorId);
                } else {
                    List<GroupMember> members = groupDao.findMembers(conn, evGroupId);
                    for (GroupMember m : members) {
                        participantDao.upsertParticipant(conn, savedEv.getId(), m.getUserId(),
                                m.getUserId().equals(actorId) ? RsvpStatus.ACCEPTED : RsvpStatus.PENDING);
                        evTargets.add(m.getUserId());
                    }
                }

                if (req.reminders() != null && !req.reminders().isEmpty()) {
                    eventReminderDao.replaceRemindersForEvent(conn, savedEv.getId(), savedEv.getStartTime(), req.reminders(), true);
                } else {
                    eventReminderDao.replaceRemindersForEvent(conn, savedEv.getId(), savedEv.getStartTime(),
                            List.of(new EventReminderDao.ReminderSlot(10, ReminderChannel.WEBSOCKET)), true);
                }

                taskDao.setScheduledEventId(conn, task.getId(), savedEv.getId());
                Event hydratedEv = eventDao.findById(conn, savedEv.getId(), actorId).orElseThrow();
                Task hydratedTask = loadTaskFull(conn, task.getId(), actorId);
                return new Outcome(hydratedTask, hydratedEv, resolveTargetUsers(conn, task), evTargets);
            });

            realtimePublisher.onEventChanged("CREATED", outcome.event(), outcome.eventTargets());
            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.taskTargets());
            return new TimeblockResult(outcome.task(), outcome.event());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo khung giờ làm việc", e);
        }
    }

    public Task unlinkTimeblock(Long actorId, Long taskId) {
        if (taskId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu taskId");
        }
        try {
            record Outcome(Task task, Set<Long> taskTargets, Event unlinkedEv, Set<Long> evTargets) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Task task = taskDao.findById(conn, taskId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy công việc"));
                permissionGuard.requireCanViewTask(conn, task, actorId);

                if (task.getScheduledEventId() == null) {
                    return new Outcome(loadTaskFull(conn, taskId, actorId), resolveTargetUsers(conn, task), null, Set.of());
                }

                Event tb = eventDao.findById(conn, task.getScheduledEventId(), actorId).orElse(null);
                if (tb != null) {
                    if (tb.isPersonal()) {
                        if (!tb.getCreatedBy().equals(actorId)) {
                            throw new ServiceException(ErrorCode.FORBIDDEN,
                                    "Chỉ chủ sở hữu khung giờ cá nhân mới được gỡ liên kết");
                        }
                    } else {
                        permissionGuard.requireCanEditEvent(conn, tb, actorId);
                    }
                } else {
                    permissionGuard.requireCanEditTask(conn, task, actorId);
                }

                taskDao.setScheduledEventId(conn, taskId, null);
                Set<Long> evTargets = tb == null ? Set.of()
                        : (tb.isPersonal() ? Set.of(tb.getCreatedBy()) : collectGroupMemberIds(conn, tb.getGroupId()));
                Event refreshedEv = tb != null ? eventDao.findById(conn, tb.getId(), actorId).orElse(null) : null;
                return new Outcome(loadTaskFull(conn, taskId, actorId), resolveTargetUsers(conn, task), refreshedEv, evTargets);
            });

            if (outcome.unlinkedEv() != null) {
                realtimePublisher.onEventChanged("UPDATED", outcome.unlinkedEv(), outcome.evTargets());
            }
            realtimePublisher.onTaskChanged(
                    "UPDATED", outcome.task(), outcome.task().getId(),
                    outcome.task().getGroupId(), outcome.task().getEventId(), outcome.taskTargets());
            return outcome.task();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi gỡ khung giờ làm việc", e);
        }
    }

    private Task loadTaskFull(Connection conn, Long taskId, Long viewerUserId) throws SQLException {
        Task t = taskDao.findById(conn, taskId, viewerUserId).orElseThrow();
        t.setChecklistItems(taskDao.findChecklistByTaskId(conn, taskId));
        t.setReminders(taskReminderDao.findByTaskId(conn, taskId));
        return t;
    }

    private Set<Long> resolveTargetUsers(Connection conn, Task task) throws SQLException {
        if (task.isPersonal()) {
            return Set.of(task.getCreatedBy());
        }
        return collectGroupMemberIds(conn, task.getGroupId());
    }

    private Set<Long> collectGroupMemberIds(Connection conn, Long groupId) throws SQLException {
        return groupDao.findMembers(conn, groupId).stream()
                .map(GroupMember::getUserId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String validateTitle(String raw) {
        String title = trimToNull(raw);
        if (title == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề công việc không được để trống");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề công việc tối đa 150 ký tự");
        }
        return title;
    }

    private static List<TaskReminderDao.ReminderSlot> validateReminders(
            List<TaskReminderDao.ReminderSlot> raw, OffsetDateTime dueAt) {
        if (raw == null) {
            return null;
        }
        if (dueAt == null) {
            return List.of();
        }
        if (raw.size() > MAX_REMINDERS) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tối đa 5 mốc nhắc nhở cho mỗi công việc");
        }
        List<TaskReminderDao.ReminderSlot> clean = new ArrayList<>();
        for (TaskReminderDao.ReminderSlot slot : raw) {
            if (slot == null) continue;
            if (slot.remindBeforeMinutes() < 0 || slot.remindBeforeMinutes() > MAX_REMIND_BEFORE_MINUTES) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                        "Mốc nhắc phải từ 0 đến 43200 phút (30 ngày)");
            }
            clean.add(new TaskReminderDao.ReminderSlot(
                    slot.remindBeforeMinutes(),
                    slot.channel() != null ? slot.channel() : ReminderChannel.WEBSOCKET));
        }
        return clean;
    }

    private static String priorityColor(TaskPriority priority) {
        if (priority == null) return "#2563EB";
        return switch (priority) {
            case URGENT -> "#EF4444";
            case HIGH -> "#F59E0B";
            case MEDIUM -> "#2563EB";
            case LOW -> "#64748B";
        };
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static ServiceException toVersionConflict(OptimisticLockException ex) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("entityId", ex.getEntityId());
        details.put("expectedVersion", ex.getExpectedVersion());
        details.put("actualVersion", ex.getActualVersion());
        return new ServiceException(
                ErrorCode.VERSION_CONFLICT,
                "Công việc vừa được người khác cập nhật (version hiện tại: " + ex.getActualVersion() + "). Vui lòng nạp lại dữ liệu mới nhất.",
                details);
    }
}
