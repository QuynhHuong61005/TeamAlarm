package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.OptimisticLockException;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.recurrence.RecurrenceEditScope;
import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import com.mycompany.teamalarm.ws.SessionRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ quản lý Lịch cá nhân & Lịch nhóm:
 * - Quy ước nhắc nhở: null -> mặc định 15 phút WEBSOCKET; mảng rỗng [] -> không nhắc.
 * - Mọi mốc nhắc có remind_at <= NOW() tự lưu/chuyển CANCELLED để tránh bắn báo thức trễ.
 * - Optimistic Locking chuyển OptimisticLockException -> ServiceException(VERSION_CONFLICT).
 * - Tự động ghi Notification cho thành viên nhóm (trừ người thao tác) và chỉ phát Realtime SAU commit.
 */
public class EventService {

    private static final List<EventReminderDao.ReminderSlot> DEFAULT_REMINDERS =
            List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET));

    private final DatabaseManager db;
    private final EventDao eventDao;
    private final EventParticipantDao participantDao;
    private final EventReminderDao reminderDao;
    private final GroupDao groupDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;
    private final AlarmFiringDao alarmFiringDao;
    private final SessionRegistry sessionRegistry;
    private final TaskDao taskDao;

    public EventService(
            DatabaseManager db,
            EventDao eventDao,
            EventParticipantDao participantDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher) {
        this(db, eventDao, participantDao, reminderDao, groupDao, notificationDao,
                permissionGuard, realtimePublisher, new AlarmFiringDao(db), null);
    }

    public EventService(
            DatabaseManager db,
            EventDao eventDao,
            EventParticipantDao participantDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            AlarmFiringDao alarmFiringDao) {
        this(db, eventDao, participantDao, reminderDao, groupDao, notificationDao,
                permissionGuard, realtimePublisher, alarmFiringDao, null);
    }

    public EventService(
            DatabaseManager db,
            EventDao eventDao,
            EventParticipantDao participantDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            AlarmFiringDao alarmFiringDao,
            SessionRegistry sessionRegistry) {
        this.db = db;
        this.eventDao = eventDao;
        this.participantDao = participantDao;
        this.reminderDao = reminderDao;
        this.groupDao = groupDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
        this.alarmFiringDao = (alarmFiringDao != null) ? alarmFiringDao : new AlarmFiringDao(db);
        this.sessionRegistry = sessionRegistry;
        this.taskDao = new TaskDao(db);
    }

    public record CreateEventRequest(
            Long groupId,
            String title,
            String description,
            String location,
            String color,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            List<EventReminderDao.ReminderSlot> reminders,
            String recurrenceRule,
            String recurrenceTimezone,
            String meetingUrl) {
        public CreateEventRequest(
                Long groupId,
                String title,
                String description,
                String location,
                String color,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                List<EventReminderDao.ReminderSlot> reminders,
                String recurrenceRule,
                String recurrenceTimezone) {
            this(groupId, title, description, location, color, startTime, endTime, reminders,
                    recurrenceRule, recurrenceTimezone, null);
        }

        public CreateEventRequest(
                Long groupId,
                String title,
                String description,
                String location,
                String color,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                List<EventReminderDao.ReminderSlot> reminders) {
            this(groupId, title, description, location, color, startTime, endTime, reminders, null, null, null);
        }
    }

    public record UpdateEventRequest(
            Long id,
            long expectedVersion,
            String title,
            String description,
            String location,
            String color,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            EventStatus status,
            List<EventReminderDao.ReminderSlot> reminders,
            String recurrenceRule,
            String recurrenceTimezone,
            RecurrenceEditScope editScope,
            OffsetDateTime occurrenceStart,
            String meetingUrl) {
        public UpdateEventRequest(
                Long id,
                long expectedVersion,
                String title,
                String description,
                String location,
                String color,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                EventStatus status,
                List<EventReminderDao.ReminderSlot> reminders,
                String recurrenceRule,
                String recurrenceTimezone,
                RecurrenceEditScope editScope,
                OffsetDateTime occurrenceStart) {
            this(id, expectedVersion, title, description, location, color, startTime, endTime, status, reminders,
                    recurrenceRule, recurrenceTimezone, editScope, occurrenceStart, null);
        }

        public UpdateEventRequest(
                Long id,
                long expectedVersion,
                String title,
                String description,
                String location,
                String color,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                EventStatus status,
                List<EventReminderDao.ReminderSlot> reminders) {
            this(id, expectedVersion, title, description, location, color, startTime, endTime, status, reminders,
                    null, null, null, null, null);
        }
    }

    public Event createEvent(Long actorId, CreateEventRequest req) {
        validateEventFields(req.title(), req.startTime(), req.endTime());
        List<EventReminderDao.ReminderSlot> effectiveReminders =
                (req.reminders() == null) ? DEFAULT_REMINDERS : req.reminders();
        validateReminderSlots(effectiveReminders);

        RecurrenceRule parsedRule = parseRuleOrNull(req.recurrenceRule());
        String normalizedTz = (parsedRule != null)
                ? RecurrenceRule.resolveZone(req.recurrenceTimezone()).getId()
                : null;
        Duration duration = Duration.between(req.startTime(), req.endTime());
        OffsetDateTime recurrenceUntil = (parsedRule != null)
                ? parsedRule.computeLastOccurrenceEnd(req.startTime(), duration, RecurrenceRule.resolveZone(normalizedTz))
                : null;

        try {
            record Outcome(Event event, List<Notification> notifications, Set<Long> targetUserIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actorMember = null;
                if (req.groupId() != null) {
                    actorMember = permissionGuard.requireGroupMember(conn, req.groupId(), actorId);
                    permissionGuard.requireCanCreateGroupEvent(actorMember);
                }

                Event event = new Event();
                event.setGroupId(req.groupId());
                event.setCreatedBy(actorId);
                event.setTitle(req.title().trim());
                event.setDescription(trimToNull(req.description()));
                event.setLocation(trimToNull(req.location()));
                event.setMeetingUrl(com.mycompany.teamalarm.util.MeetingUrlValidator.normalizeAndValidate(req.meetingUrl()));
                event.setColor(trimToNull(req.color()) != null ? req.color().trim() : "#3B82F6");
                event.setStartTime(req.startTime());
                event.setEndTime(req.endTime());
                event.setStatus(EventStatus.SCHEDULED);
                if (parsedRule != null) {
                    event.setRecurrenceRule(parsedRule.toRruleString());
                    event.setRecurrenceUntil(recurrenceUntil);
                    event.setRecurrenceTimezone(normalizedTz);
                }

                Event saved = eventDao.insert(conn, event);

                Set<Long> targetUserIds = new LinkedHashSet<>();
                List<Notification> notifications = new ArrayList<>();

                if (saved.isPersonal()) {
                    participantDao.upsertParticipant(conn, saved.getId(), actorId, RsvpStatus.ACCEPTED);
                    targetUserIds.add(actorId);
                } else {
                    participantDao.addAllGroupMembersToEvent(conn, saved.getId(), saved.getGroupId(), actorId);
                    List<GroupMember> members = groupDao.findMembers(conn, saved.getGroupId());
                    for (GroupMember m : members) {
                        targetUserIds.add(m.getUserId());
                        if (!m.getUserId().equals(actorId)) {
                            String msg = String.format("%s đã tạo lịch nhóm \"%s\" trong nhóm \"%s\".",
                                    actorMember.getFullName(), saved.getTitle(), saved.getGroupName());
                            notifications.add(new Notification(
                                    m.getUserId(), saved.getId(), null, NotificationType.EVENT_CREATED,
                                    "Lịch nhóm mới", msg));
                        }
                    }
                }

                List<EventReminder> savedReminders;
                if (parsedRule != null) {
                    savedReminders = scheduleRemindersForMaster(conn, saved, effectiveReminders);
                } else {
                    savedReminders = reminderDao.replaceRemindersForEvent(
                            conn, saved.getId(), saved.getStartTime(), effectiveReminders, true);
                }
                List<Notification> savedNotifs = notifications.isEmpty()
                        ? List.of()
                        : notificationDao.insertBatch(conn, notifications);

                saved.setReminders(savedReminders);
                saved.setParticipants(participantDao.findByEventId(conn, saved.getId()));
                return new Outcome(saved, savedNotifs, targetUserIds);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onEventChanged("CREATED", outcome.event(), outcome.targetUserIds());
            return outcome.event();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo lịch trình", e);
        }
    }

    public Event getEventDetail(Long actorId, Long eventId) {
        try (Connection conn = db.getConnection()) {
            Event event = eventDao.findById(conn, eventId, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
            permissionGuard.requireCanViewEvent(conn, event, actorId);
            event.setParticipants(participantDao.findByEventId(conn, eventId));
            event.setReminders(reminderDao.findByEventId(conn, eventId));
            return event;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải chi tiết sự kiện", e);
        }
    }

    public Event updateEvent(Long actorId, UpdateEventRequest req) {
        if (req.id() == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã sự kiện cần cập nhật");
        }
        validateEventFields(req.title(), req.startTime(), req.endTime());
        if (req.reminders() != null) {
            validateReminderSlots(req.reminders());
        }

        try {
            record Outcome(
                    Event event,
                    List<Notification> notifications,
                    Set<Long> targetUserIds,
                    Map<Long, Set<Long>> dismissedFirings,
                    String dismissReason) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Event existing = eventDao.findById(conn, req.id(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                permissionGuard.requireCanEditEvent(conn, existing, actorId);

                boolean timeChanged = !existing.getStartTime().isEqual(req.startTime())
                        || !existing.getEndTime().isEqual(req.endTime());
                AlarmFiringStatus termStatus = (req.status() == EventStatus.CANCELLED)
                        ? AlarmFiringStatus.CANCELLED
                        : AlarmFiringStatus.SUPERSEDED;
                RecurrenceEditScope scope = (req.editScope() != null) ? req.editScope() : RecurrenceEditScope.ALL;
                Map<Long, Set<Long>> dismissedFirings = new LinkedHashMap<>();
                Event updated;

                if (existing.getParentEventId() != null) {
                    // Đang chỉnh sửa một bản ghi ngoại lệ của chuỗi lặp
                    if (scope == RecurrenceEditScope.THIS) {
                        updated = updateStandaloneOrExceptionRow(conn, existing, req.expectedVersion(), req, null, null, null);
                        if (timeChanged || req.status() == EventStatus.CANCELLED) {
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                    conn, existing.getId(), termStatus, null));
                        }
                    } else if (scope == RecurrenceEditScope.ALL) {
                        Event master = eventDao.findById(conn, existing.getParentEventId(), actorId)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy chuỗi sự kiện gốc"));
                        permissionGuard.requireCanEditEvent(conn, master, actorId);
                        updated = updateRecurringMasterAll(conn, master, master.getVersion(), req, existing.getRecurrenceInstanceStart());
                        if (timeChanged || req.status() == EventStatus.CANCELLED) {
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                    conn, master.getId(), termStatus, null));
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                    conn, master.getId(), termStatus, null));
                        }
                    } else {
                        Event master = eventDao.findById(conn, existing.getParentEventId(), actorId)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy chuỗi sự kiện gốc"));
                        permissionGuard.requireCanEditEvent(conn, master, actorId);
                        OffsetDateTime splitStart = existing.getRecurrenceInstanceStart();
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, master.getId(), termStatus, splitStart));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEventFrom(
                                conn, master.getId(), termStatus, splitStart));
                        updated = splitSeriesAndCreateFollowing(conn, actorId, master, master.getVersion(), splitStart, req);
                    }
                } else if (existing.getRecurrenceRule() != null) {
                    // Đang chỉnh sửa một sự kiện gốc có lặp lại
                    if (scope == RecurrenceEditScope.THIS) {
                        if (req.occurrenceStart() == null) {
                            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                    "Cần truyền occurrenceStart khi chỉ sửa một buổi lặp (THIS)");
                        }
                        updated = upsertExceptionForOccurrence(conn, actorId, existing, req.occurrenceStart(), req);
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                conn, existing.getId(), termStatus, req.occurrenceStart()));
                    } else if (scope == RecurrenceEditScope.THIS_AND_FOLLOWING) {
                        if (req.occurrenceStart() == null) {
                            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                    "Cần truyền occurrenceStart khi sửa từ buổi này trở đi (THIS_AND_FOLLOWING)");
                        }
                        if (req.occurrenceStart().isEqual(existing.getStartTime())) {
                            updated = updateRecurringMasterAll(conn, existing, req.expectedVersion(), req, req.occurrenceStart());
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                    conn, existing.getId(), termStatus, null));
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                    conn, existing.getId(), termStatus, null));
                        } else {
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                    conn, existing.getId(), termStatus, req.occurrenceStart()));
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEventFrom(
                                    conn, existing.getId(), termStatus, req.occurrenceStart()));
                            updated = splitSeriesAndCreateFollowing(
                                    conn, actorId, existing, req.expectedVersion(), req.occurrenceStart(), req);
                        }
                    } else {
                        updated = updateRecurringMasterAll(conn, existing, req.expectedVersion(), req, req.occurrenceStart());
                        if (timeChanged || req.status() == EventStatus.CANCELLED) {
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                    conn, existing.getId(), termStatus, null));
                            dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                    conn, existing.getId(), termStatus, null));
                        }
                    }
                } else {
                    // Sự kiện đơn lẻ bình thường (cho phép thêm mới quy tắc lặp)
                    RecurrenceRule newRule = parseRuleOrNull(req.recurrenceRule());
                    String newTz = (newRule != null)
                            ? RecurrenceRule.resolveZone(req.recurrenceTimezone()).getId()
                            : null;
                    OffsetDateTime newUntil = (newRule != null)
                            ? newRule.computeLastOccurrenceEnd(
                                    req.startTime(),
                                    Duration.between(req.startTime(), req.endTime()),
                                    RecurrenceRule.resolveZone(newTz))
                            : null;
                    updated = updateStandaloneOrExceptionRow(
                            conn, existing, req.expectedVersion(), req,
                            newRule != null ? newRule.toRruleString() : null,
                            newUntil,
                            newTz);
                    if (timeChanged || req.status() == EventStatus.CANCELLED) {
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                conn, existing.getId(), termStatus, null));
                    }
                }

                updated.setReminders(reminderDao.findByEventId(conn, updated.getId()));
                updated.setParticipants(participantDao.findByEventId(conn, updated.getId()));

                Set<Long> targetUserIds = new LinkedHashSet<>();
                List<Notification> savedNotifs = List.of();
                if (updated.isPersonal()) {
                    targetUserIds.add(actorId);
                } else {
                    List<GroupMember> members = groupDao.findMembers(conn, updated.getGroupId());
                    List<Notification> notifications = new ArrayList<>();
                    for (GroupMember m : members) {
                        targetUserIds.add(m.getUserId());
                        if (!m.getUserId().equals(actorId)) {
                            String msg = String.format("Lịch \"%s\" trong nhóm \"%s\" vừa được cập nhật.",
                                    updated.getTitle(), updated.getGroupName());
                            notifications.add(new Notification(
                                    m.getUserId(), updated.getId(), null, NotificationType.EVENT_UPDATED,
                                    "Cập nhật lịch nhóm", msg));
                        }
                    }
                    if (!notifications.isEmpty()) {
                        savedNotifs = notificationDao.insertBatch(conn, notifications);
                    }
                }
                return new Outcome(updated, savedNotifs, targetUserIds, dismissedFirings, termStatus.name());
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onEventChanged("UPDATED", outcome.event(), outcome.targetUserIds());
            for (Map.Entry<Long, Set<Long>> e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), outcome.dismissReason(), null, e.getValue());
            }
            return outcome.event();
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật lịch trình", e);
        }
    }

    public Event cancelEvent(Long actorId, Long eventId, long expectedVersion) {
        return cancelEvent(actorId, eventId, expectedVersion, null, null);
    }

    public Event cancelEvent(
            Long actorId,
            Long eventId,
            long expectedVersion,
            RecurrenceEditScope editScope,
            OffsetDateTime occurrenceStart) {
        try {
            record Outcome(
                    Event event,
                    List<Notification> notifications,
                    Set<Long> targetUserIds,
                    Map<Long, Set<Long>> dismissedFirings) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Event existing = eventDao.findById(conn, eventId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                permissionGuard.requireCanEditEvent(conn, existing, actorId);

                RecurrenceEditScope scope = (editScope != null) ? editScope : RecurrenceEditScope.ALL;
                Map<Long, Set<Long>> dismissedFirings = new LinkedHashMap<>();
                Event cancelled;

                if (existing.getParentEventId() != null) {
                    if (scope == RecurrenceEditScope.THIS) {
                        cancelled = eventDao.cancelEvent(conn, eventId, expectedVersion)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                conn, eventId, AlarmFiringStatus.CANCELLED, null));
                        Event master = eventDao.findById(conn, existing.getParentEventId(), actorId).orElse(null);
                        if (master != null && master.getRecurrenceRule() != null) {
                            scheduleRemindersForMaster(conn, master, getCurrentReminderSlots(conn, master.getId()));
                        }
                    } else if (scope == RecurrenceEditScope.THIS_AND_FOLLOWING) {
                        Event master = eventDao.findById(conn, existing.getParentEventId(), actorId)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy chuỗi sự kiện gốc"));
                        permissionGuard.requireCanEditEvent(conn, master, actorId);
                        OffsetDateTime fromInc = existing.getRecurrenceInstanceStart();
                        cancelled = truncateSeriesFrom(conn, master, master.getVersion(), fromInc, true);
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, master.getId(), AlarmFiringStatus.CANCELLED, fromInc));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEventFrom(
                                conn, master.getId(), AlarmFiringStatus.CANCELLED, fromInc));
                    } else {
                        Event master = eventDao.findById(conn, existing.getParentEventId(), actorId)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy chuỗi sự kiện gốc"));
                        permissionGuard.requireCanEditEvent(conn, master, actorId);
                        cancelled = eventDao.cancelEvent(conn, master.getId(), master.getVersion())
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                        eventDao.cancelChildExceptions(conn, master.getId());
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                conn, master.getId(), AlarmFiringStatus.CANCELLED, null));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, master.getId(), AlarmFiringStatus.CANCELLED, null));
                    }
                } else if (existing.getRecurrenceRule() != null && scope == RecurrenceEditScope.THIS) {
                    if (occurrenceStart == null) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Cần truyền occurrenceStart khi hủy một buổi lặp (THIS)");
                    }
                    cancelled = cancelSingleOccurrence(conn, actorId, existing, occurrenceStart);
                    dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                            conn, eventId, AlarmFiringStatus.CANCELLED, occurrenceStart));
                } else if (existing.getRecurrenceRule() != null && scope == RecurrenceEditScope.THIS_AND_FOLLOWING) {
                    if (occurrenceStart == null) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Cần truyền occurrenceStart khi hủy từ buổi này trở đi (THIS_AND_FOLLOWING)");
                    }
                    if (occurrenceStart.isEqual(existing.getStartTime())) {
                        cancelled = eventDao.cancelEvent(conn, eventId, expectedVersion)
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                        eventDao.cancelChildExceptions(conn, eventId);
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                                conn, eventId, AlarmFiringStatus.CANCELLED, null));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, eventId, AlarmFiringStatus.CANCELLED, null));
                    } else {
                        cancelled = truncateSeriesFrom(conn, existing, expectedVersion, occurrenceStart, true);
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, eventId, AlarmFiringStatus.CANCELLED, occurrenceStart));
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEventFrom(
                                conn, eventId, AlarmFiringStatus.CANCELLED, occurrenceStart));
                    }
                } else {
                    cancelled = eventDao.cancelEvent(conn, eventId, expectedVersion)
                            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                    if (existing.getRecurrenceRule() != null) {
                        eventDao.cancelChildExceptions(conn, eventId);
                        dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForChildExceptions(
                                conn, eventId, AlarmFiringStatus.CANCELLED, null));
                    }
                    dismissedFirings.putAll(alarmFiringDao.closeActiveFiringsForEvent(
                            conn, eventId, AlarmFiringStatus.CANCELLED, null));
                }

                cancelled.setReminders(reminderDao.findByEventId(conn, cancelled.getId()));
                cancelled.setParticipants(participantDao.findByEventId(conn, cancelled.getId()));

                Set<Long> targetUserIds = new LinkedHashSet<>();
                List<Notification> savedNotifs = List.of();
                if (cancelled.isPersonal()) {
                    targetUserIds.add(actorId);
                } else {
                    List<GroupMember> members = groupDao.findMembers(conn, cancelled.getGroupId());
                    List<Notification> notifications = new ArrayList<>();
                    for (GroupMember m : members) {
                        targetUserIds.add(m.getUserId());
                        if (!m.getUserId().equals(actorId)) {
                            String msg = String.format("Lịch \"%s\" trong nhóm \"%s\" đã bị hủy.",
                                    cancelled.getTitle(), cancelled.getGroupName());
                            notifications.add(new Notification(
                                    m.getUserId(), cancelled.getId(), null, NotificationType.EVENT_CANCELLED,
                                    "Hủy lịch nhóm", msg));
                        }
                    }
                    if (!notifications.isEmpty()) {
                        savedNotifs = notificationDao.insertBatch(conn, notifications);
                    }
                }
                return new Outcome(cancelled, savedNotifs, targetUserIds, dismissedFirings);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onEventChanged("CANCELLED", outcome.event(), outcome.targetUserIds());
            for (Map.Entry<Long, Set<Long>> e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), "CANCELLED", null, e.getValue());
            }
            return outcome.event();
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi hủy lịch trình", e);
        }
    }

    public void hardDeleteEvent(Long actorId, Long eventId) {
        hardDeleteEvent(actorId, eventId, null, null);
    }

    public void hardDeleteEvent(
            Long actorId,
            Long eventId,
            RecurrenceEditScope editScope,
            OffsetDateTime occurrenceStart) {
        try {
            record Outcome(
                    Event deletedEvent,
                    Set<Long> targetUserIds,
                    Map<Long, Set<Long>> dismissedFirings,
                    List<TaskDao.AffectedTaskRef> affectedTasks) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Event existing = eventDao.findById(conn, eventId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                RecurrenceEditScope scope = (editScope != null) ? editScope : RecurrenceEditScope.ALL;

                Set<Long> targetIds = new LinkedHashSet<>();
                if (existing.isPersonal()) {
                    targetIds.add(actorId);
                } else {
                    targetIds.addAll(groupDao.findMembers(conn, existing.getGroupId()).stream()
                            .map(GroupMember::getUserId)
                            .collect(Collectors.toSet()));
                }

                if (existing.getRecurrenceRule() != null && scope == RecurrenceEditScope.THIS) {
                    if (occurrenceStart == null) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Cần truyền occurrenceStart khi xóa một buổi lặp (THIS)");
                    }
                    permissionGuard.requireCanEditEvent(conn, existing, actorId);
                    cancelSingleOccurrence(conn, actorId, existing, occurrenceStart);
                    Map<Long, Set<Long>> dis = alarmFiringDao.closeActiveFiringsForEvent(
                            conn, eventId, AlarmFiringStatus.CANCELLED, occurrenceStart);
                    return new Outcome(existing, targetIds, dis, List.of());
                }
                if (existing.getRecurrenceRule() != null && scope == RecurrenceEditScope.THIS_AND_FOLLOWING) {
                    if (occurrenceStart == null) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Cần truyền occurrenceStart khi xóa từ buổi này trở đi (THIS_AND_FOLLOWING)");
                    }
                    permissionGuard.requireCanEditEvent(conn, existing, actorId);
                    if (!occurrenceStart.isEqual(existing.getStartTime())) {
                        truncateSeriesFrom(conn, existing, existing.getVersion(), occurrenceStart, false);
                        Map<Long, Set<Long>> dis = alarmFiringDao.closeActiveFiringsForEvent(
                                conn, eventId, AlarmFiringStatus.CANCELLED, null);
                        return new Outcome(existing, targetIds, dis, List.of());
                    }
                }

                permissionGuard.requireCanHardDeleteEvent(conn, existing, actorId);
                List<TaskDao.AffectedTaskRef> affectedTasks = taskDao.findTasksReferencingEvent(conn, eventId);
                Map<Long, Set<Long>> dis = alarmFiringDao.closeActiveFiringsForEvent(
                        conn, eventId, AlarmFiringStatus.CANCELLED, null);
                eventDao.hardDelete(conn, eventId);
                return new Outcome(existing, targetIds, dis, affectedTasks);
            });

            realtimePublisher.onEventChanged("DELETED", outcome.deletedEvent(), outcome.targetUserIds());
            for (Map.Entry<Long, Set<Long>> e : outcome.dismissedFirings().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), "CANCELLED", null, e.getValue());
            }
            for (TaskDao.AffectedTaskRef ref : outcome.affectedTasks()) {
                realtimePublisher.onTaskChanged("UPDATED", null, ref.taskId(), ref.groupId(), null, outcome.targetUserIds());
            }
        } catch (OptimisticLockException ex) {
            throw toVersionConflict(ex);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa vĩnh viễn sự kiện", e);
        }
    }

    public Map<RsvpStatus, Integer> respondRsvp(Long actorId, Long eventId, RsvpStatus rsvpStatus) {
        if (rsvpStatus == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trạng thái RSVP không hợp lệ");
        }
        try {
            record AlarmRosterUpdate(Long firingId, OffsetDateTime occurrenceStart, List<AlarmRecipientState> roster) {
            }
            record Outcome(
                    Event event,
                    Map<RsvpStatus, Integer> stats,
                    Set<Long> targetUserIds,
                    List<AlarmRosterUpdate> alarmUpdates) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                Event event = eventDao.findById(conn, eventId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                permissionGuard.requireCanViewEvent(conn, event, actorId);

                participantDao.upsertParticipant(conn, eventId, actorId, rsvpStatus);
                event.setCurrentUserRsvp(rsvpStatus);
                Map<RsvpStatus, Integer> stats = participantDao.countRsvpStats(conn, eventId);

                List<AlarmRosterUpdate> updates = new ArrayList<>();
                if (rsvpStatus == RsvpStatus.DECLINED) {
                    List<Long> affectedFirings = alarmFiringDao.supersedeUserActiveAlarmsForEvent(conn, eventId, actorId);
                    for (Long fid : affectedFirings) {
                        AlarmFiring af = alarmFiringDao.findFiringWithEvent(conn, fid).orElse(null);
                        List<AlarmRecipientState> roster = (event.getGroupId() != null)
                                ? alarmFiringDao.findRosterByFiringId(conn, fid)
                                : List.of();
                        updates.add(new AlarmRosterUpdate(fid, af != null ? af.getOccurrenceStart() : null, roster));
                    }
                }

                Set<Long> targetIds = new LinkedHashSet<>();
                if (event.isPersonal()) {
                    targetIds.add(actorId);
                } else {
                    targetIds.addAll(groupDao.findMembers(conn, event.getGroupId()).stream()
                            .map(GroupMember::getUserId)
                            .collect(Collectors.toSet()));
                }
                return new Outcome(event, stats, targetIds, updates);
            });

            realtimePublisher.onEventChanged("RSVP_UPDATED", outcome.event(), outcome.targetUserIds());
            for (AlarmRosterUpdate u : outcome.alarmUpdates()) {
                realtimePublisher.onAlarmDismissed(u.firingId(), "SUPERSEDED", null, Set.of(actorId));
                if (!outcome.event().isPersonal()) {
                    if (sessionRegistry != null && u.roster() != null && !u.roster().isEmpty()) {
                        Set<Long> onlineIds = sessionRegistry.getOnlineUserIds(
                                u.roster().stream().map(AlarmRecipientState::getUserId).toList());
                        for (AlarmRecipientState item : u.roster()) {
                            item.setOnline(onlineIds.contains(item.getUserId()));
                        }
                    }
                    realtimePublisher.onAlarmStateChanged(
                            u.firingId(), eventId, u.occurrenceStart(), u.roster(), outcome.targetUserIds());
                }
            }
            return outcome.stats();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi phản hồi RSVP", e);
        }
    }

    public List<Event> getUnifiedCalendar(
            Long actorId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) {
        validateRange(rangeStart, rangeEnd);
        try (Connection conn = db.getConnection()) {
            return getExpandedCalendarForUser(conn, actorId, rangeStart, rangeEnd, includeCancelled);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải lịch tổng hợp", e);
        }
    }

    public List<Event> getExpandedCalendarForUser(
            Connection conn,
            Long targetUserId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        List<Event> raw = eventDao.findUnifiedCalendarForUser(conn, targetUserId, rangeStart, rangeEnd, includeCancelled);
        return expandEventsInRange(conn, raw, targetUserId, rangeStart, rangeEnd, includeCancelled);
    }

    public List<Event> getPersonalCalendar(
            Long actorId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) {
        validateRange(rangeStart, rangeEnd);
        try (Connection conn = db.getConnection()) {
            List<Event> raw = eventDao.findPersonalEvents(conn, actorId, rangeStart, rangeEnd, includeCancelled);
            return expandEventsInRange(conn, raw, actorId, rangeStart, rangeEnd, includeCancelled);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải lịch cá nhân", e);
        }
    }

    public List<Event> getGroupCalendar(
            Long actorId,
            Long groupId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) {
        validateRange(rangeStart, rangeEnd);
        try (Connection conn = db.getConnection()) {
            permissionGuard.requireGroupMember(conn, groupId, actorId);
            List<Event> raw = eventDao.findGroupEvents(conn, groupId, actorId, rangeStart, rangeEnd, includeCancelled);
            return expandEventsInRange(conn, raw, actorId, rangeStart, rangeEnd, includeCancelled);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải lịch nhóm", e);
        }
    }

    private List<Event> expandEventsInRange(
            Connection conn,
            List<Event> rawEvents,
            Long viewerUserId,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            boolean includeCancelled) throws SQLException {
        if (rawEvents.isEmpty()) {
            return List.of();
        }
        List<Long> masterIds = new ArrayList<>();
        for (Event ev : rawEvents) {
            if (ev.getRecurrenceRule() != null && ev.getParentEventId() == null) {
                masterIds.add(ev.getId());
            }
        }

        Map<String, Event> exceptionByKey = new HashMap<>();
        List<Event> exceptions = List.of();
        if (!masterIds.isEmpty()) {
            exceptions = eventDao.findExceptionsForMastersInWindow(
                    conn, masterIds, viewerUserId, rangeStart.minusDays(7), rangeEnd.plusDays(7));
            for (Event exc : exceptions) {
                if (exc.getParentEventId() != null && exc.getRecurrenceInstanceStart() != null) {
                    String key = exc.getParentEventId() + ":" + exc.getRecurrenceInstanceStart().toInstant().toEpochMilli();
                    exceptionByKey.put(key, exc);
                }
            }
        }

        List<Event> result = new ArrayList<>();
        Set<Long> addedIds = new HashSet<>();

        for (Event ev : rawEvents) {
            if (ev.getRecurrenceRule() != null && ev.getParentEventId() == null) {
                if (!includeCancelled && ev.getStatus() == EventStatus.CANCELLED) {
                    continue;
                }
                RecurrenceRule rule;
                try {
                    rule = RecurrenceRule.parse(ev.getRecurrenceRule());
                } catch (IllegalArgumentException e) {
                    continue;
                }
                ZoneId zone = RecurrenceRule.resolveZone(ev.getRecurrenceTimezone());
                Duration duration = Duration.between(ev.getStartTime(), ev.getEndTime());
                if (duration.isNegative()) {
                    duration = Duration.ZERO;
                }
                List<RecurrenceRule.Occurrence> occs = rule.expandOccurrences(
                        ev.getStartTime(), duration, zone, rangeStart, rangeEnd, 500);
                for (RecurrenceRule.Occurrence occ : occs) {
                    String key = ev.getId() + ":" + occ.start().toInstant().toEpochMilli();
                    if (exceptionByKey.containsKey(key)) {
                        continue;
                    }
                    result.add(ev.copyForOccurrence(occ.start(), occ.end()));
                }
            } else {
                if (!includeCancelled && ev.getStatus() == EventStatus.CANCELLED) {
                    continue;
                }
                if (ev.getStartTime().isBefore(rangeEnd) && ev.getEndTime().isAfter(rangeStart)) {
                    if (addedIds.add(ev.getId())) {
                        result.add(ev);
                    }
                }
            }
        }

        for (Event exc : exceptions) {
            if (!includeCancelled && exc.getStatus() == EventStatus.CANCELLED) {
                continue;
            }
            if (exc.getStartTime().isBefore(rangeEnd) && exc.getEndTime().isAfter(rangeStart)) {
                if (addedIds.add(exc.getId())) {
                    result.add(exc);
                }
            }
        }

        result.sort(Comparator.comparing(Event::getStartTime).thenComparing(Event::getId));
        return result;
    }

    private Event updateStandaloneOrExceptionRow(
            Connection conn,
            Event existing,
            long expectedVersion,
            UpdateEventRequest req,
            String recurrenceRule,
            OffsetDateTime recurrenceUntil,
            String recurrenceTimezone) throws SQLException {
        Event toUpdate = new Event();
        toUpdate.setId(existing.getId());
        toUpdate.setGroupId(existing.getGroupId());
        toUpdate.setCreatedBy(existing.getCreatedBy());
        toUpdate.setVersion(expectedVersion);
        toUpdate.setTitle(req.title().trim());
        toUpdate.setDescription(trimToNull(req.description()));
        toUpdate.setLocation(trimToNull(req.location()));
        toUpdate.setMeetingUrl(com.mycompany.teamalarm.util.MeetingUrlValidator.resolveUpdatedUrl(
                req.meetingUrl(), existing.getMeetingUrl()));
        toUpdate.setColor(trimToNull(req.color()) != null ? req.color().trim() : existing.getColor());
        toUpdate.setStartTime(req.startTime());
        toUpdate.setEndTime(req.endTime());
        toUpdate.setStatus(req.status() != null ? req.status() : existing.getStatus());
        toUpdate.setRecurrenceRule(recurrenceRule);
        toUpdate.setRecurrenceUntil(recurrenceUntil);
        toUpdate.setRecurrenceTimezone(recurrenceTimezone);

        Event updated = eventDao.update(conn, toUpdate)
                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));

        if (recurrenceRule != null) {
            List<EventReminderDao.ReminderSlot> slots = (req.reminders() != null)
                    ? req.reminders()
                    : getCurrentReminderSlots(conn, updated.getId());
            scheduleRemindersForMaster(conn, updated, slots);
        } else if (req.reminders() != null) {
            reminderDao.replaceRemindersForEvent(conn, updated.getId(), updated.getStartTime(), req.reminders(), true);
        }
        return updated;
    }

    private Event updateRecurringMasterAll(
            Connection conn,
            Event master,
            long expectedVersion,
            UpdateEventRequest req,
            OffsetDateTime referenceOccStart) throws SQLException {
        OffsetDateTime newStart = req.startTime();
        OffsetDateTime newEnd = req.endTime();
        if (referenceOccStart != null && !referenceOccStart.isEqual(master.getStartTime())) {
            Duration shift = Duration.between(referenceOccStart, req.startTime());
            Duration newDur = Duration.between(req.startTime(), req.endTime());
            newStart = master.getStartTime().plus(shift);
            newEnd = newStart.plus(newDur);
        }

        String newRuleStr;
        String newTz;
        OffsetDateTime newUntil = null;
        if (req.recurrenceRule() == null) {
            newRuleStr = master.getRecurrenceRule();
            newTz = master.getRecurrenceTimezone();
        } else if (req.recurrenceRule().isBlank()) {
            newRuleStr = null;
            newTz = null;
        } else {
            RecurrenceRule parsed = parseRuleOrNull(req.recurrenceRule());
            newRuleStr = parsed.toRruleString();
            newTz = RecurrenceRule.resolveZone(
                    req.recurrenceTimezone() != null ? req.recurrenceTimezone() : master.getRecurrenceTimezone()).getId();
        }
        if (newRuleStr != null) {
            RecurrenceRule parsed = RecurrenceRule.parse(newRuleStr);
            newTz = RecurrenceRule.resolveZone(newTz).getId();
            newUntil = parsed.computeLastOccurrenceEnd(
                    newStart, Duration.between(newStart, newEnd), RecurrenceRule.resolveZone(newTz));
        }

        Event toUpdate = new Event();
        toUpdate.setId(master.getId());
        toUpdate.setGroupId(master.getGroupId());
        toUpdate.setCreatedBy(master.getCreatedBy());
        toUpdate.setVersion(expectedVersion);
        toUpdate.setTitle(req.title().trim());
        toUpdate.setDescription(trimToNull(req.description()));
        toUpdate.setLocation(trimToNull(req.location()));
        toUpdate.setMeetingUrl(com.mycompany.teamalarm.util.MeetingUrlValidator.resolveUpdatedUrl(
                req.meetingUrl(), master.getMeetingUrl()));
        toUpdate.setColor(trimToNull(req.color()) != null ? req.color().trim() : master.getColor());
        toUpdate.setStartTime(newStart);
        toUpdate.setEndTime(newEnd);
        toUpdate.setStatus(req.status() != null ? req.status() : master.getStatus());
        toUpdate.setRecurrenceRule(newRuleStr);
        toUpdate.setRecurrenceUntil(newUntil);
        toUpdate.setRecurrenceTimezone(newTz);

        Event updated = eventDao.update(conn, toUpdate)
                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));

        List<EventReminderDao.ReminderSlot> slots = (req.reminders() != null)
                ? req.reminders()
                : getCurrentReminderSlots(conn, updated.getId());
        if (newRuleStr != null) {
            scheduleRemindersForMaster(conn, updated, slots);
        } else {
            reminderDao.replaceRemindersForEvent(conn, updated.getId(), updated.getStartTime(), slots, true);
        }
        return updated;
    }

    private Event upsertExceptionForOccurrence(
            Connection conn,
            Long actorId,
            Event master,
            OffsetDateTime occurrenceStart,
            UpdateEventRequest req) throws SQLException {
        Optional<Event> existingExcOpt = eventDao.findExceptionByMasterAndInstance(
                conn, master.getId(), occurrenceStart, actorId);
        List<EventReminderDao.ReminderSlot> slots = (req.reminders() != null)
                ? req.reminders()
                : getCurrentReminderSlots(conn, master.getId());

        Event saved;
        if (existingExcOpt.isPresent()) {
            Event existingExc = existingExcOpt.get();
            saved = updateStandaloneOrExceptionRow(conn, existingExc, existingExc.getVersion(), req, null, null, null);
        } else {
            Event exc = new Event();
            exc.setGroupId(master.getGroupId());
            exc.setCreatedBy(actorId);
            exc.setTitle(req.title().trim());
            exc.setDescription(trimToNull(req.description()));
            exc.setLocation(trimToNull(req.location()));
            exc.setMeetingUrl(com.mycompany.teamalarm.util.MeetingUrlValidator.resolveUpdatedUrl(
                    req.meetingUrl(), master.getMeetingUrl()));
            exc.setColor(trimToNull(req.color()) != null ? req.color().trim() : master.getColor());
            exc.setStartTime(req.startTime());
            exc.setEndTime(req.endTime());
            exc.setStatus(req.status() != null ? req.status() : EventStatus.SCHEDULED);
            exc.setParentEventId(master.getId());
            exc.setRecurrenceInstanceStart(occurrenceStart);

            saved = eventDao.insert(conn, exc);
            if (saved.isPersonal()) {
                participantDao.upsertParticipant(conn, saved.getId(), actorId, RsvpStatus.ACCEPTED);
            } else {
                participantDao.addAllGroupMembersToEvent(conn, saved.getId(), saved.getGroupId(), actorId);
            }
            reminderDao.replaceRemindersForEvent(conn, saved.getId(), saved.getStartTime(), slots, true);
        }

        // Cập nhật lại nhắc nhở của chuỗi gốc phòng trường hợp buổi vừa sửa là buổi sắp nhắc
        scheduleRemindersForMaster(conn, master, getCurrentReminderSlots(conn, master.getId()));
        return saved;
    }

    private Event splitSeriesAndCreateFollowing(
            Connection conn,
            Long actorId,
            Event master,
            long expectedVersion,
            OffsetDateTime splitStart,
            UpdateEventRequest req) throws SQLException {
        RecurrenceRule oldRule = RecurrenceRule.parse(master.getRecurrenceRule());
        ZoneId oldZone = RecurrenceRule.resolveZone(master.getRecurrenceTimezone());
        int prefixCount = oldRule.countOccurrencesBefore(master.getStartTime(), oldZone, splitStart);
        Duration oldDuration = Duration.between(master.getStartTime(), master.getEndTime());

        RecurrenceRule truncatedRule = oldRule.withUntil(splitStart.minusSeconds(1));
        OffsetDateTime truncatedUntil = truncatedRule.computeLastOccurrenceEnd(
                master.getStartTime(), oldDuration, oldZone);
        eventDao.updateRecurrenceBounds(
                conn, master.getId(), expectedVersion, truncatedRule.toRruleString(), truncatedUntil);
        eventDao.deleteChildExceptionsFrom(conn, master.getId(), splitStart);
        scheduleRemindersForMaster(conn,
                eventDao.findById(conn, master.getId(), actorId).orElse(master),
                getCurrentReminderSlots(conn, master.getId()));

        RecurrenceRule newRule;
        if (req.recurrenceRule() != null) {
            newRule = parseRuleOrNull(req.recurrenceRule());
        } else if (oldRule.getCount() != null) {
            int remaining = Math.max(1, oldRule.getCount() - prefixCount);
            newRule = oldRule.withCount(remaining);
        } else {
            newRule = oldRule;
        }

        String newTz = (newRule != null)
                ? RecurrenceRule.resolveZone(
                        req.recurrenceTimezone() != null ? req.recurrenceTimezone() : master.getRecurrenceTimezone()).getId()
                : null;
        Duration newDur = Duration.between(req.startTime(), req.endTime());
        OffsetDateTime newUntil = (newRule != null)
                ? newRule.computeLastOccurrenceEnd(req.startTime(), newDur, RecurrenceRule.resolveZone(newTz))
                : null;

        Event nextMaster = new Event();
        nextMaster.setGroupId(master.getGroupId());
        nextMaster.setCreatedBy(actorId);
        nextMaster.setTitle(req.title().trim());
        nextMaster.setDescription(trimToNull(req.description()));
        nextMaster.setLocation(trimToNull(req.location()));
        nextMaster.setMeetingUrl(com.mycompany.teamalarm.util.MeetingUrlValidator.resolveUpdatedUrl(
                req.meetingUrl(), master.getMeetingUrl()));
        nextMaster.setColor(trimToNull(req.color()) != null ? req.color().trim() : master.getColor());
        nextMaster.setStartTime(req.startTime());
        nextMaster.setEndTime(req.endTime());
        nextMaster.setStatus(req.status() != null ? req.status() : EventStatus.SCHEDULED);
        if (newRule != null) {
            nextMaster.setRecurrenceRule(newRule.toRruleString());
            nextMaster.setRecurrenceUntil(newUntil);
            nextMaster.setRecurrenceTimezone(newTz);
        }

        Event saved = eventDao.insert(conn, nextMaster);
        if (saved.isPersonal()) {
            participantDao.upsertParticipant(conn, saved.getId(), actorId, RsvpStatus.ACCEPTED);
        } else {
            participantDao.addAllGroupMembersToEvent(conn, saved.getId(), saved.getGroupId(), actorId);
        }

        List<EventReminderDao.ReminderSlot> slots = (req.reminders() != null)
                ? req.reminders()
                : getCurrentReminderSlots(conn, master.getId());
        if (newRule != null) {
            scheduleRemindersForMaster(conn, saved, slots);
        } else {
            reminderDao.replaceRemindersForEvent(conn, saved.getId(), saved.getStartTime(), slots, true);
        }
        return saved;
    }

    private Event cancelSingleOccurrence(
            Connection conn,
            Long actorId,
            Event master,
            OffsetDateTime occurrenceStart) throws SQLException {
        Optional<Event> existingExcOpt = eventDao.findExceptionByMasterAndInstance(
                conn, master.getId(), occurrenceStart, actorId);
        Event cancelled;
        if (existingExcOpt.isPresent()) {
            Event existingExc = existingExcOpt.get();
            cancelled = eventDao.cancelEvent(conn, existingExc.getId(), existingExc.getVersion())
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
        } else {
            Duration dur = Duration.between(master.getStartTime(), master.getEndTime());
            Event tombstone = new Event();
            tombstone.setGroupId(master.getGroupId());
            tombstone.setCreatedBy(actorId);
            tombstone.setTitle(master.getTitle());
            tombstone.setDescription(master.getDescription());
            tombstone.setLocation(master.getLocation());
            tombstone.setMeetingUrl(master.getMeetingUrl());
            tombstone.setColor(master.getColor());
            tombstone.setStartTime(occurrenceStart);
            tombstone.setEndTime(occurrenceStart.plus(dur));
            tombstone.setStatus(EventStatus.CANCELLED);
            tombstone.setParentEventId(master.getId());
            tombstone.setRecurrenceInstanceStart(occurrenceStart);
            cancelled = eventDao.insert(conn, tombstone);
        }
        scheduleRemindersForMaster(conn, master, getCurrentReminderSlots(conn, master.getId()));
        return cancelled;
    }

    private Event truncateSeriesFrom(
            Connection conn,
            Event master,
            long expectedVersion,
            OffsetDateTime fromInclusive,
            boolean cancelChildrenInsteadOfDelete) throws SQLException {
        RecurrenceRule oldRule = RecurrenceRule.parse(master.getRecurrenceRule());
        ZoneId zone = RecurrenceRule.resolveZone(master.getRecurrenceTimezone());
        Duration dur = Duration.between(master.getStartTime(), master.getEndTime());
        RecurrenceRule truncated = oldRule.withUntil(fromInclusive.minusSeconds(1));
        OffsetDateTime truncatedUntil = truncated.computeLastOccurrenceEnd(master.getStartTime(), dur, zone);

        Event updated = eventDao.updateRecurrenceBounds(
                conn, master.getId(), expectedVersion, truncated.toRruleString(), truncatedUntil)
                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
        if (cancelChildrenInsteadOfDelete) {
            eventDao.cancelChildExceptionsFrom(conn, master.getId(), fromInclusive);
        } else {
            eventDao.deleteChildExceptionsFrom(conn, master.getId(), fromInclusive);
        }
        scheduleRemindersForMaster(conn, updated, getCurrentReminderSlots(conn, master.getId()));
        return updated;
    }

    private List<EventReminder> scheduleRemindersForMaster(
            Connection conn,
            Event master,
            List<EventReminderDao.ReminderSlot> slots) throws SQLException {
        if (master.getStatus() == EventStatus.CANCELLED || master.getRecurrenceRule() == null) {
            reminderDao.cancelPendingByEventId(conn, master.getId());
            return List.of();
        }
        RecurrenceRule rule = RecurrenceRule.parse(master.getRecurrenceRule());
        ZoneId zone = RecurrenceRule.resolveZone(master.getRecurrenceTimezone());
        Duration duration = Duration.between(master.getStartTime(), master.getEndTime());
        if (duration.isNegative()) {
            duration = Duration.ZERO;
        }
        Set<Instant> excluded = eventDao.findExceptionInstanceStartsFrom(conn, master.getId(), master.getStartTime());
        OffsetDateTime now = OffsetDateTime.now();

        List<EventReminderDao.ScheduledReminderSlot> scheduled = new ArrayList<>();
        if (slots != null) {
            for (EventReminderDao.ReminderSlot slot : slots) {
                if (slot == null) {
                    continue;
                }
                Optional<RecurrenceRule.Occurrence> nextOcc = rule.findNextOccurrenceAfter(
                        master.getStartTime(), duration, zone, now, slot.remindBeforeMinutes(), excluded);
                if (nextOcc.isPresent()) {
                    OffsetDateTime remindAt = nextOcc.get().start().minusMinutes(slot.remindBeforeMinutes());
                    scheduled.add(new EventReminderDao.ScheduledReminderSlot(
                            slot.remindBeforeMinutes(),
                            slot.channel(),
                            remindAt,
                            com.mycompany.teamalarm.model.ReminderStatus.PENDING));
                } else {
                    OffsetDateTime remindAt = master.getStartTime().minusMinutes(slot.remindBeforeMinutes());
                    scheduled.add(new EventReminderDao.ScheduledReminderSlot(
                            slot.remindBeforeMinutes(),
                            slot.channel(),
                            remindAt,
                            com.mycompany.teamalarm.model.ReminderStatus.CANCELLED));
                }
            }
        }
        return reminderDao.replaceRecurringRemindersForEvent(conn, master.getId(), scheduled);
    }

    private List<EventReminderDao.ReminderSlot> getCurrentReminderSlots(Connection conn, Long eventId) throws SQLException {
        List<EventReminder> existing = reminderDao.findByEventId(conn, eventId);
        List<EventReminderDao.ReminderSlot> slots = new ArrayList<>(existing.size());
        for (EventReminder r : existing) {
            slots.add(new EventReminderDao.ReminderSlot(r.getRemindBeforeMinutes(), r.getChannel()));
        }
        return slots;
    }

    private static RecurrenceRule parseRuleOrNull(String rawRule) {
        if (rawRule == null || rawRule.isBlank()) {
            return null;
        }
        try {
            return RecurrenceRule.parse(rawRule);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, e.getMessage());
        }
    }

    public List<Event> getDeltaSync(Long actorId, OffsetDateTime since) {
        if (since == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mốc thời gian đồng bộ 'since'");
        }
        try {
            return eventDao.findVisibleUpdatedSince(actorId, since);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi đồng bộ delta lịch trình", e);
        }
    }

    public List<Event> searchEvents(
            Long actorId,
            String keyword,
            Long groupId,
            RsvpStatus rsvpStatus,
            boolean includeCancelled,
            int limit) {
        try (Connection conn = db.getConnection()) {
            if (groupId != null) {
                permissionGuard.requireGroupMember(conn, groupId, actorId);
            }
            return eventDao.searchVisibleEvents(conn, actorId, keyword, groupId, rsvpStatus, includeCancelled, limit);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tìm kiếm sự kiện", e);
        }
    }

    private static void validateEventFields(String title, OffsetDateTime startTime, OffsetDateTime endTime) {
        if (title == null || title.isBlank()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề sự kiện không được để trống");
        }
        if (startTime == null || endTime == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thời gian bắt đầu và kết thúc không được để trống");
        }
        if (endTime.isBefore(startTime)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thời gian kết thúc phải lớn hơn hoặc bằng thời gian bắt đầu");
        }
    }

    private static void validateRange(OffsetDateTime start, OffsetDateTime end) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khoảng thời gian truy vấn không hợp lệ");
        }
    }

    private static void validateReminderSlots(List<EventReminderDao.ReminderSlot> slots) {
        for (EventReminderDao.ReminderSlot slot : slots) {
            if (slot == null || slot.remindBeforeMinutes() < 0) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Số phút nhắc trước phải lớn hơn hoặc bằng 0");
            }
        }
    }

    private static ServiceException toVersionConflict(OptimisticLockException ex) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", ex.getEntityId());
        details.put("expectedVersion", ex.getExpectedVersion());
        details.put("actualVersion", ex.getActualVersion());
        return new ServiceException(ErrorCode.VERSION_CONFLICT, ex.getMessage(), details, ex);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
