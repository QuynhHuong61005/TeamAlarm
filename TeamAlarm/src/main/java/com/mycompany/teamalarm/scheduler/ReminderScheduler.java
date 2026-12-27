package com.mycompany.teamalarm.scheduler;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.TaskAlarmDao;
import com.mycompany.teamalarm.dao.TaskDao;
import com.mycompany.teamalarm.dao.TaskReminderDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventReminder;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskAlarmFiring;
import com.mycompany.teamalarm.model.TaskAlarmTriggerKind;
import com.mycompany.teamalarm.model.TaskReminder;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import com.mycompany.teamalarm.ws.SessionRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bộ lập lịch chạy nền cho TeamAlarm:
 * 1. Tự động hoàn tất các lịch đã kết thúc (SCHEDULED -> COMPLETED) và dọn nhắc nhở PENDING còn sót.
 * 2. Quét nhắc nhở đến hạn bằng Partial Index + FOR UPDATE SKIP LOCKED (mặc định mỗi 5 giây),
 *    lưu Notification, đẩy PUSH NOTIFICATION_NEW + REMINDER_TRIGGERED qua WebSocket và gửi Email bất đồng bộ.
 */
public class ReminderScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(ReminderScheduler.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final DatabaseManager db;
    private final EventDao eventDao;
    private final EventReminderDao reminderDao;
    private final EventParticipantDao participantDao;
    private final GroupDao groupDao;
    private final NotificationDao notificationDao;
    private final RealtimePublisher realtimePublisher;
    private final EmailSender emailSender;
    private final AlarmFiringDao alarmFiringDao;
    private final MeetingPollDao meetingPollDao;
    private final SessionRegistry sessionRegistry;
    private final TaskDao taskDao;
    private final TaskReminderDao taskReminderDao;
    private final TaskAlarmDao taskAlarmDao;
    private final UserDao userDao;

    private final long scanIntervalSeconds;
    private final int batchSize;
    private final long completeIntervalSeconds;

    private ScheduledExecutorService executor;

    public ReminderScheduler(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            EventParticipantDao participantDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            RealtimePublisher realtimePublisher,
            EmailSender emailSender,
            long scanIntervalSeconds,
            int batchSize,
            long completeIntervalSeconds) {
        this(db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                realtimePublisher, emailSender, new AlarmFiringDao(db), new MeetingPollDao(db), null,
                scanIntervalSeconds, batchSize, completeIntervalSeconds);
    }

    public ReminderScheduler(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            EventParticipantDao participantDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            RealtimePublisher realtimePublisher,
            EmailSender emailSender,
            AlarmFiringDao alarmFiringDao,
            SessionRegistry sessionRegistry,
            long scanIntervalSeconds,
            int batchSize,
            long completeIntervalSeconds) {
        this(db, eventDao, reminderDao, participantDao, groupDao, notificationDao,
                realtimePublisher, emailSender, alarmFiringDao, new MeetingPollDao(db), sessionRegistry,
                scanIntervalSeconds, batchSize, completeIntervalSeconds);
    }

    public ReminderScheduler(
            DatabaseManager db,
            EventDao eventDao,
            EventReminderDao reminderDao,
            EventParticipantDao participantDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            RealtimePublisher realtimePublisher,
            EmailSender emailSender,
            AlarmFiringDao alarmFiringDao,
            MeetingPollDao meetingPollDao,
            SessionRegistry sessionRegistry,
            long scanIntervalSeconds,
            int batchSize,
            long completeIntervalSeconds) {
        this.db = db;
        this.eventDao = eventDao;
        this.reminderDao = reminderDao;
        this.participantDao = participantDao;
        this.groupDao = groupDao;
        this.notificationDao = notificationDao;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
        this.emailSender = emailSender;
        this.alarmFiringDao = (alarmFiringDao != null) ? alarmFiringDao : new AlarmFiringDao(db);
        this.meetingPollDao = (meetingPollDao != null) ? meetingPollDao : new MeetingPollDao(db);
        this.sessionRegistry = sessionRegistry;
        this.taskDao = new TaskDao(db);
        this.taskReminderDao = new TaskReminderDao(db);
        this.taskAlarmDao = new TaskAlarmDao(db);
        this.userDao = new UserDao(db);
        this.scanIntervalSeconds = Math.max(1L, scanIntervalSeconds);
        this.batchSize = Math.max(1, batchSize);
        this.completeIntervalSeconds = Math.max(5L, completeIntervalSeconds);
    }

    public synchronized void start() {
        if (executor != null && !executor.isShutdown()) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "TeamAlarm-ReminderScheduler");
            t.setDaemon(true);
            return t;
        });

        // Chạy dọn lịch đã kết thúc ngay lập tức TRƯỚC lần quét nhắc nhở đầu tiên
        executor.scheduleAtFixedRate(
                this::safeAutoCompleteCycle,
                0L,
                completeIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safeReminderScanCycle,
                2L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safeSnoozeScanCycle,
                3L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safePollDeadlineCycle,
                4L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safeTaskReminderScanCycle,
                2L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safeTaskOverdueScanCycle,
                3L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        executor.scheduleAtFixedRate(
                this::safeTaskSnoozeScanCycle,
                4L,
                scanIntervalSeconds,
                TimeUnit.SECONDS);

        LOG.info("ReminderScheduler đã khởi chạy (scan={}s, batch={}, autoComplete={}s).",
                scanIntervalSeconds, batchSize, completeIntervalSeconds);
    }

    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
            executor = null;
            LOG.info("ReminderScheduler đã dừng.");
        }
    }

    private void safeAutoCompleteCycle() {
        try {
            int count = runAutoCompleteCycle();
            if (count > 0) {
                LOG.info("Auto-complete đã chuyển {} sự kiện quá hạn sang COMPLETED.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi chạy chu kỳ auto-complete sự kiện: {}", e.getMessage());
        }
    }

    private void safeReminderScanCycle() {
        try {
            int count = runReminderScanCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã xử lý {} mốc nhắc nhở đến hạn.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét nhắc nhở đến hạn: {}", e.getMessage());
        }
    }

    private void safeSnoozeScanCycle() {
        try {
            int count = runSnoozeScanCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã kích hoạt lại {} báo thức Snooze đến hạn.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét báo thức Snooze đến hạn: {}", e.getMessage());
        }
    }

    private void safePollDeadlineCycle() {
        try {
            int count = runPollDeadlineCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã tự đóng {} cuộc bình chọn quá hạn.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét hạn chót cuộc bình chọn: {}", e.getMessage());
        }
    }

    private void safeTaskReminderScanCycle() {
        try {
            int count = runTaskReminderScanCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã xử lý {} mốc nhắc hạn công việc.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét mốc nhắc hạn công việc: {}", e.getMessage());
        }
    }

    private void safeTaskOverdueScanCycle() {
        try {
            int count = runTaskOverdueScanCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã phát cảnh báo quá hạn cho {} công việc.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét công việc quá hạn: {}", e.getMessage());
        }
    }

    private void safeTaskSnoozeScanCycle() {
        try {
            int count = runTaskSnoozeScanCycle();
            if (count > 0) {
                LOG.info("ReminderScheduler đã kích hoạt lại {} báo thức Snooze công việc.", count);
            }
        } catch (Exception e) {
            LOG.error("Lỗi khi quét Snooze công việc: {}", e.getMessage());
        }
    }

    public int runTaskReminderScanCycle() throws SQLException {
        record Dispatch(
                TaskReminder reminder,
                RealtimePublisher.TaskAlarmTriggerMessage alarm,
                Set<Long> alarmRecipients,
                List<Notification> notifications,
                Map<Long, Set<Long>> dismissedFirings,
                List<User> emailUsers) {
        }
        List<Dispatch> dispatches = db.inTransaction(conn -> {
            List<TaskReminder> due = taskReminderDao.claimDueReminders(conn, batchSize);
            if (due.isEmpty()) {
                return List.of();
            }
            List<Dispatch> out = new ArrayList<>(due.size());
            for (TaskReminder r : due) {
                Set<Long> recipients = resolveTaskAlarmRecipients(conn, r.getGroupId(), r.getCreatedBy(), r.getAssigneeId());
                if (recipients.isEmpty()) {
                    continue;
                }
                Map<Long, Set<Long>> dismissed = taskAlarmDao.supersedeActiveFiringsForTask(conn, r.getTaskId());
                TaskAlarmFiring af = new TaskAlarmFiring();
                af.setTaskId(r.getTaskId());
                af.setTaskReminderId(r.getId());
                af.setTriggerKind(TaskAlarmTriggerKind.REMINDER);
                af.setDueAtSnapshot(r.getTaskDueAt());
                af.setRemindBeforeMinutes(r.getRemindBeforeMinutes());
                af.setStatus(AlarmFiringStatus.ACTIVE);
                TaskAlarmFiring saved = taskAlarmDao.insertFiring(conn, af);
                taskAlarmDao.insertRecipientsBatch(conn, saved.getId(), new ArrayList<>(recipients));

                String dueText = r.getTaskDueAt() != null
                        ? r.getTaskDueAt().atZoneSameInstant(VN_ZONE).format(TIME_FMT) : "";
                String msgText = String.format("Công việc \"%s\" sẽ đến hạn lúc %s (nhắc trước %d phút).",
                        r.getTaskTitle(), dueText, r.getRemindBeforeMinutes());

                List<Notification> notifs = new ArrayList<>();
                List<User> emailUsers = new ArrayList<>();
                for (Long uid : recipients) {
                    notifs.add(notificationDao.insert(conn, new Notification(
                            uid, null, null, r.getTaskId(),
                            NotificationType.TASK_REMINDER,
                            "Nhắc hạn: " + r.getTaskTitle(),
                            msgText)));
                    if (r.getChannel() == ReminderChannel.EMAIL || r.getChannel() == ReminderChannel.BOTH) {
                        userDao.findById(conn, uid).ifPresent(emailUsers::add);
                    }
                }
                String assigneeName = r.getAssigneeId() != null
                        ? userDao.findById(conn, r.getAssigneeId()).map(User::getFullName).orElse(null) : null;
                RealtimePublisher.TaskAlarmTriggerMessage alarmMsg = new RealtimePublisher.TaskAlarmTriggerMessage(
                        saved.getId(), r.getTaskId(), r.getGroupId(), r.getGroupName(),
                        r.getTaskTitle(), r.getTaskDescription(), r.getTaskPriority(),
                        r.getTaskDueAt(), r.getRemindBeforeMinutes(),
                        TaskAlarmTriggerKind.REMINDER.name(), "SCHEDULED", null,
                        r.getAssigneeId(), assigneeName);
                out.add(new Dispatch(r, alarmMsg, recipients, notifs, dismissed, emailUsers));
            }
            return out;
        });

        for (Dispatch d : dispatches) {
            for (var e : d.dismissedFirings().entrySet()) {
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), "SUPERSEDED", null, e.getValue());
            }
            realtimePublisher.onNotificationsCreated(d.notifications());
            if (d.reminder().getChannel() == ReminderChannel.WEBSOCKET || d.reminder().getChannel() == ReminderChannel.BOTH) {
                realtimePublisher.onTaskAlarmTriggered(d.alarm(), d.alarmRecipients());
            }
            if (!d.emailUsers().isEmpty() && emailSender != null) {
                emailSender.sendTaskReminderAsync(d.reminder(), d.emailUsers());
            }
        }
        return dispatches.size();
    }

    public int runTaskOverdueScanCycle() throws SQLException {
        record Dispatch(
                Task task,
                RealtimePublisher.TaskAlarmTriggerMessage alarm,
                Set<Long> alarmRecipients,
                Set<Long> taskChangedTargets,
                List<Notification> notifications,
                Map<Long, Set<Long>> dismissedFirings,
                List<User> emailUsers) {
        }
        List<Dispatch> dispatches = db.inTransaction(conn -> {
            List<Task> overdueTasks = taskDao.claimOverdueTasks(conn, batchSize);
            if (overdueTasks.isEmpty()) {
                return List.of();
            }
            List<Dispatch> out = new ArrayList<>(overdueTasks.size());
            for (Task t : overdueTasks) {
                Set<Long> alarmRecipients = resolveTaskAlarmRecipients(conn, t.getGroupId(), t.getCreatedBy(), t.getAssigneeId());
                Set<Long> allTargets = new LinkedHashSet<>();
                if (t.isPersonal()) {
                    allTargets.add(t.getCreatedBy());
                } else {
                    for (GroupMember m : groupDao.findMembers(conn, t.getGroupId())) {
                        allTargets.add(m.getUserId());
                    }
                }

                Map<Long, Set<Long>> dismissed = taskAlarmDao.supersedeActiveFiringsForTask(conn, t.getId());
                TaskAlarmFiring af = new TaskAlarmFiring();
                af.setTaskId(t.getId());
                af.setTriggerKind(TaskAlarmTriggerKind.OVERDUE);
                af.setDueAtSnapshot(t.getDueAt());
                af.setRemindBeforeMinutes(0);
                af.setStatus(AlarmFiringStatus.ACTIVE);
                TaskAlarmFiring saved = taskAlarmDao.insertFiring(conn, af);
                taskAlarmDao.insertRecipientsBatch(conn, saved.getId(), new ArrayList<>(alarmRecipients));

                String dueText = t.getDueAt() != null
                        ? t.getDueAt().atZoneSameInstant(VN_ZONE).format(TIME_FMT) : "";
                String msgText = String.format("Công việc \"%s\" đã quá hạn lúc %s.", t.getTitle(), dueText);

                Set<Long> notifRecipients = new LinkedHashSet<>(alarmRecipients);
                if (!t.isPersonal()) {
                    for (GroupMember m : groupDao.findMembers(conn, t.getGroupId())) {
                        if (m.getRoleCode() == GroupRoleCode.OWNER || m.getRoleCode() == GroupRoleCode.ADMIN) {
                            notifRecipients.add(m.getUserId());
                        }
                    }
                }

                List<Notification> notifs = new ArrayList<>();
                List<User> emailUsers = new ArrayList<>();
                for (Long uid : notifRecipients) {
                    notifs.add(notificationDao.insert(conn, new Notification(
                            uid, t.getEventId(), null, t.getId(),
                            NotificationType.TASK_OVERDUE,
                            "QUÁ HẠN: " + t.getTitle(),
                            msgText)));
                    if (alarmRecipients.contains(uid)) {
                        userDao.findById(conn, uid).ifPresent(emailUsers::add);
                    }
                }

                RealtimePublisher.TaskAlarmTriggerMessage alarmMsg = new RealtimePublisher.TaskAlarmTriggerMessage(
                        saved.getId(), t.getId(), t.getGroupId(), t.getGroupName(),
                        t.getTitle(), t.getDescription(), t.getPriority(),
                        t.getDueAt(), 0,
                        TaskAlarmTriggerKind.OVERDUE.name(), "SCHEDULED", null,
                        t.getAssigneeId(), t.getAssigneeFullName());
                out.add(new Dispatch(t, alarmMsg, alarmRecipients, allTargets, notifs, dismissed, emailUsers));
            }
            return out;
        });

        for (Dispatch d : dispatches) {
            for (var e : d.dismissedFirings().entrySet()) {
                realtimePublisher.onTaskAlarmDismissed(e.getKey(), "SUPERSEDED", null, e.getValue());
            }
            realtimePublisher.onNotificationsCreated(d.notifications());
            realtimePublisher.onTaskAlarmTriggered(d.alarm(), d.alarmRecipients());
            realtimePublisher.onTaskChanged(
                    "UPDATED", d.task(), d.task().getId(),
                    d.task().getGroupId(), d.task().getEventId(), d.taskChangedTargets());
            if (!d.emailUsers().isEmpty() && emailSender != null) {
                emailSender.sendTaskOverdueAsync(d.task(), d.emailUsers());
            }
        }
        return dispatches.size();
    }

    public int runTaskSnoozeScanCycle() throws SQLException {
        record SnoozeDispatch(RealtimePublisher.TaskAlarmTriggerMessage msg, Long userId, boolean inactive) {
        }
        List<SnoozeDispatch> dispatches = db.inTransaction(conn -> {
            List<TaskAlarmDao.ClaimedTaskSnooze> claimed = taskAlarmDao.claimDueSnoozes(conn, batchSize);
            List<SnoozeDispatch> out = new ArrayList<>(claimed.size());
            for (TaskAlarmDao.ClaimedTaskSnooze cs : claimed) {
                TaskAlarmFiring af = cs.firing();
                RealtimePublisher.TaskAlarmTriggerMessage msg = new RealtimePublisher.TaskAlarmTriggerMessage(
                        af.getId(), af.getTaskId(), af.getGroupId(), af.getGroupName(),
                        af.getTaskTitle(), af.getTaskDescription(), af.getTaskPriority(),
                        af.getTaskDueAt(), af.getRemindBeforeMinutes(),
                        af.getTriggerKind().name(), "SNOOZE", null,
                        af.getAssigneeId(), af.getAssigneeFullName());
                out.add(new SnoozeDispatch(msg, cs.userId(), cs.expiredOrInactive()));
            }
            return out;
        });

        for (SnoozeDispatch d : dispatches) {
            if (!d.inactive()) {
                realtimePublisher.onTaskAlarmTriggered(d.msg(), Set.of(d.userId()));
            }
        }
        return dispatches.size();
    }

    private Set<Long> resolveTaskAlarmRecipients(
            java.sql.Connection conn, Long groupId, Long createdBy, Long assigneeId) throws SQLException {
        if (assigneeId != null) {
            return Set.of(assigneeId);
        }
        Set<Long> out = new LinkedHashSet<>();
        if (createdBy != null) {
            out.add(createdBy);
        }
        if (groupId != null) {
            for (GroupMember m : groupDao.findMembers(conn, groupId)) {
                if (m.getRoleCode() == GroupRoleCode.OWNER || m.getRoleCode() == GroupRoleCode.ADMIN) {
                    out.add(m.getUserId());
                }
            }
        }
        return out;
    }

    /**
     * Tự động đóng các cuộc bình chọn đang OPEN nhưng đã qua deadline_at, báo cho người tạo vào chốt.
     */
    public int runPollDeadlineCycle() throws SQLException {
        record ClosedPollDispatch(MeetingPoll poll, Notification creatorNotif, Set<Long> memberIds) {
        }
        List<ClosedPollDispatch> dispatches = db.inTransaction(conn -> {
            List<MeetingPoll> expired = meetingPollDao.claimExpiredOpenPolls(conn, batchSize);
            if (expired.isEmpty()) {
                return List.of();
            }
            List<ClosedPollDispatch> out = new ArrayList<>(expired.size());
            for (MeetingPoll poll : expired) {
                String title = "Bình chọn đã hết hạn: " + poll.getTitle();
                String msg = String.format("Cuộc bình chọn \"%s\" trong nhóm \"%s\" đã hết hạn nhận phiếu, hãy chọn khung giờ để chốt lịch.",
                        poll.getTitle(), poll.getGroupName());
                Notification notif = notificationDao.insert(conn, new Notification(
                        poll.getCreatedBy(), null, null, NotificationType.POLL_CLOSED, title, msg));
                Set<Long> memberIds = new LinkedHashSet<>(alarmFiringDao.findGroupMemberIdsForFiring(conn, poll.getGroupId()));
                out.add(new ClosedPollDispatch(poll, notif, memberIds));
            }
            return out;
        });

        for (ClosedPollDispatch d : dispatches) {
            realtimePublisher.onNotificationsCreated(List.of(d.creatorNotif()));
            realtimePublisher.onPollChanged("CLOSED", d.poll(), d.poll().getId(), d.poll().getGroupId(), d.memberIds());
        }
        return dispatches.size();
    }

    /**
     * Chuyển tất cả lịch SCHEDULED có end_time < NOW() sang COMPLETED, hủy nhắc nhở PENDING còn sót,
     * đóng mọi alarm_firings đang ACTIVE liên quan, rồi phát EVENT_CHANGED + ALARM_DISMISSED sau commit.
     */
    public int runAutoCompleteCycle() throws SQLException {
        record CompletedDispatch(Event event, Set<Long> targetUserIds, Map<Long, Set<Long>> dismissedFirings) {
        }
        List<CompletedDispatch> dispatches = db.inTransaction(conn -> {
            List<Event> completed = eventDao.completeExpiredEvents(conn);
            if (completed.isEmpty()) {
                return List.of();
            }
            List<CompletedDispatch> result = new ArrayList<>(completed.size());
            for (Event ev : completed) {
                Map<Long, Set<Long>> dismissed = alarmFiringDao.closeActiveFiringsForEvent(
                        conn, ev.getId(), AlarmFiringStatus.COMPLETED, null);
                Set<Long> targetIds = new LinkedHashSet<>();
                if (ev.isPersonal()) {
                    targetIds.add(ev.getCreatedBy());
                } else {
                    for (GroupMember m : groupDao.findMembers(conn, ev.getGroupId())) {
                        targetIds.add(m.getUserId());
                    }
                }
                result.add(new CompletedDispatch(ev, targetIds, dismissed));
            }
            return result;
        });

        for (CompletedDispatch d : dispatches) {
            realtimePublisher.onEventChanged("COMPLETED", d.event(), d.targetUserIds());
            for (Map.Entry<Long, Set<Long>> e : d.dismissedFirings().entrySet()) {
                realtimePublisher.onAlarmDismissed(e.getKey(), "COMPLETED", null, e.getValue());
            }
        }
        return dispatches.size();
    }

    /**
     * Quét và chiếm quyền (claim) lô nhắc nhở đến hạn, lưu Notification & alarm_firings trong cùng Transaction,
     * sau đó mới đẩy WebSocket (ALARM_DISMISSED cho phiên cũ + NOTIFICATION_NEW + REMINDER_TRIGGERED) và gửi Email.
     */
    public int runReminderScanCycle() throws SQLException {
        record WsAlarmDispatch(
                EventReminder reminder,
                RealtimePublisher.AlarmTriggerMessage alarmMessage,
                Set<Long> targetUserIds) {
        }
        record EmailReminderDispatch(EventReminder reminder, List<User> recipients) {
        }
        record ScanOutcome(
                int claimedCount,
                List<Notification> savedNotifications,
                Map<Long, Set<Long>> supersededDismissals,
                List<WsAlarmDispatch> wsDispatches,
                List<EmailReminderDispatch> emailDispatches) {
        }

        ScanOutcome outcome = db.inTransaction(conn -> {
            List<EventReminder> claimed = reminderDao.claimDueReminders(conn, batchSize);
            if (claimed.isEmpty()) {
                return new ScanOutcome(0, List.of(), Map.of(), List.of(), List.of());
            }

            List<Notification> allSavedNotifications = new ArrayList<>();
            Map<Long, Set<Long>> allSuperseded = new LinkedHashMap<>();
            List<WsAlarmDispatch> wsDispatches = new ArrayList<>();
            List<EmailReminderDispatch> emailDispatches = new ArrayList<>();

            for (EventReminder r : claimed) {
                List<User> recipients = participantDao.findReminderRecipients(conn, r.getEventId());
                if (recipients.isEmpty()) {
                    continue;
                }

                ReminderChannel ch = r.getChannel() != null ? r.getChannel() : ReminderChannel.WEBSOCKET;
                boolean sendWs = (ch == ReminderChannel.WEBSOCKET || ch == ReminderChannel.BOTH);
                boolean sendEmail = (ch == ReminderChannel.EMAIL || ch == ReminderChannel.BOTH);

                if (sendWs) {
                    String title = "Nhắc nhở: " + (r.getEventTitle() != null ? r.getEventTitle() : "Sự kiện");
                    String message = buildReminderMessage(r);
                    List<Notification> toInsert = new ArrayList<>(recipients.size());
                    List<Long> recipientIds = new ArrayList<>(recipients.size());
                    Set<Long> targetUserIds = new LinkedHashSet<>();
                    for (User u : recipients) {
                        recipientIds.add(u.getId());
                        targetUserIds.add(u.getId());
                        toInsert.add(new Notification(
                                u.getId(), r.getEventId(), r.getId(), NotificationType.REMINDER, title, message));
                    }
                    allSavedNotifications.addAll(notificationDao.insertBatch(conn, toInsert));

                    // Thay thế mọi phiên ACTIVE cũ của cùng (event_id, occurrence_start)
                    OffsetDateTime occStart = r.getEventStartTime();
                    OffsetDateTime occEnd = r.getEventEndTime();
                    Long firingId = null;
                    List<AlarmRecipientState> teamRoster = null;
                    if (occStart != null && occEnd != null && occEnd.isAfter(OffsetDateTime.now())) {
                        allSuperseded.putAll(alarmFiringDao.supersedeActiveFiringsForOccurrence(
                                conn, r.getEventId(), occStart));
                        AlarmFiring firing = new AlarmFiring();
                        firing.setEventId(r.getEventId());
                        firing.setReminderId(r.getId());
                        firing.setOccurrenceStart(occStart);
                        firing.setOccurrenceEnd(occEnd);
                        firing.setRemindBeforeMinutes(r.getRemindBeforeMinutes());
                        firing.setStatus(AlarmFiringStatus.ACTIVE);
                        AlarmFiring savedFiring = alarmFiringDao.insertFiring(conn, firing);
                        firingId = savedFiring.getId();
                        alarmFiringDao.insertRecipientsBatch(conn, firingId, recipientIds);
                        if (r.getGroupId() != null) {
                            teamRoster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, firingId));
                        }
                    }

                    RealtimePublisher.AlarmTriggerMessage alarmMsg = new RealtimePublisher.AlarmTriggerMessage(
                            firingId,
                            r.getId(),
                            r.getEventId(),
                            r.getRemindBeforeMinutes(),
                            ch.name(),
                            r.getEventTitle(),
                            r.getEventDescription(),
                            r.getEventLocation(),
                            r.getEventMeetingUrl(),
                            occStart,
                            occEnd,
                            r.getGroupId(),
                            r.getGroupName(),
                            r.getGroupId() != null ? loadEventCreatorId(conn, r.getEventId()) : null,
                            "SCHEDULED",
                            null,
                            teamRoster);
                    wsDispatches.add(new WsAlarmDispatch(r, alarmMsg, targetUserIds));
                }

                if (sendEmail) {
                    emailDispatches.add(new EmailReminderDispatch(r, recipients));
                }

                // Nếu là sự kiện lặp -> tự động dời chính dòng reminder này sang buổi lặp kế tiếp chưa bị ngoại lệ
                if (r.getRecurrenceRule() != null
                        && r.getSeriesStartTime() != null
                        && r.getSeriesEndTime() != null
                        && r.getEventStartTime() != null) {
                    try {
                        RecurrenceRule rule = RecurrenceRule.parse(r.getRecurrenceRule());
                        ZoneId zone = RecurrenceRule.resolveZone(r.getRecurrenceTimezone());
                        Duration duration = Duration.between(r.getSeriesStartTime(), r.getSeriesEndTime());
                        if (duration.isNegative()) {
                            duration = Duration.ZERO;
                        }
                        Set<Instant> excluded = eventDao.findExceptionInstanceStartsFrom(
                                conn, r.getEventId(), r.getEventStartTime());
                        Optional<RecurrenceRule.Occurrence> nextOcc = rule.findNextOccurrenceAfter(
                                r.getSeriesStartTime(),
                                duration,
                                zone,
                                OffsetDateTime.now(),
                                r.getRemindBeforeMinutes(),
                                excluded,
                                r.getEventStartTime());
                        if (nextOcc.isPresent()) {
                            OffsetDateTime nextRemindAt = nextOcc.get().start().minusMinutes(r.getRemindBeforeMinutes());
                            reminderDao.rescheduleReminderRow(conn, r.getId(), nextRemindAt);
                        }
                    } catch (IllegalArgumentException parseEx) {
                        LOG.warn("Không thể phân tích quy tắc lặp '{}' cho eventId={}: {}",
                                r.getRecurrenceRule(), r.getEventId(), parseEx.getMessage());
                    }
                }
            }

            return new ScanOutcome(claimed.size(), allSavedNotifications, allSuperseded, wsDispatches, emailDispatches);
        });

        // CHỈ phát realtime & gửi email SAU KHI Transaction CSDL đã commit thành công
        for (Map.Entry<Long, Set<Long>> e : outcome.supersededDismissals().entrySet()) {
            realtimePublisher.onAlarmDismissed(e.getKey(), "SUPERSEDED", null, e.getValue());
        }
        if (!outcome.savedNotifications().isEmpty()) {
            realtimePublisher.onNotificationsCreated(outcome.savedNotifications());
        }
        for (WsAlarmDispatch ws : outcome.wsDispatches()) {
            Long fid = ws.alarmMessage().firingId();
            if (fid != null && outcome.supersededDismissals().containsKey(fid)) {
                continue; // Không đẩy báo thức đã bị thay thế ngay trong cùng lô quét
            }
            if (fid != null) {
                realtimePublisher.onAlarmTriggered(ws.alarmMessage(), ws.targetUserIds());
            } else {
                realtimePublisher.onReminderTriggered(ws.reminder(), ws.targetUserIds());
            }
        }
        if (emailSender != null) {
            for (EmailReminderDispatch mail : outcome.emailDispatches()) {
                emailSender.sendReminderAsync(mail.reminder(), mail.recipients());
            }
        }

        return outcome.claimedCount();
    }

    /**
     * Quét các báo thức đang SNOOZED đã đến hạn snooze_until <= NOW() bằng FOR UPDATE SKIP LOCKED.
     * Chỉ đổ chuông lại cho riêng người dùng đã hẹn snooze; tự hủy nếu sự kiện đã kết thúc/hủy.
     */
    public int runSnoozeScanCycle() throws SQLException {
        record SnoozeDispatch(
                RealtimePublisher.AlarmTriggerMessage message,
                Long targetUserId,
                Set<Long> groupMemberIds,
                boolean expiredOrInactive) {
        }
        List<SnoozeDispatch> dispatches = db.inTransaction(conn -> {
            List<AlarmFiringDao.ClaimedSnooze> claimed = alarmFiringDao.claimDueSnoozes(conn, batchSize);
            if (claimed.isEmpty()) {
                return List.of();
            }
            List<SnoozeDispatch> out = new ArrayList<>();
            for (AlarmFiringDao.ClaimedSnooze cs : claimed) {
                AlarmFiring af = cs.firing();
                List<AlarmRecipientState> roster = null;
                Set<Long> memberIds = Set.of();
                if (af.getGroupId() != null) {
                    roster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, af.getId()));
                    memberIds = new LinkedHashSet<>(alarmFiringDao.findGroupMemberIdsForFiring(conn, af.getGroupId()));
                }
                RealtimePublisher.AlarmTriggerMessage msg = new RealtimePublisher.AlarmTriggerMessage(
                        af.getId(),
                        af.getReminderId(),
                        af.getEventId(),
                        af.getRemindBeforeMinutes(),
                        "WEBSOCKET",
                        af.getEventTitle(),
                        af.getEventDescription(),
                        af.getEventLocation(),
                        af.getEventMeetingUrl(),
                        af.getOccurrenceStart(),
                        af.getOccurrenceEnd(),
                        af.getGroupId(),
                        af.getGroupName(),
                        af.getEventCreatedBy(),
                        "SNOOZE",
                        null,
                        roster);
                out.add(new SnoozeDispatch(msg, cs.userId(), memberIds, cs.expiredOrInactive()));
            }
            return out;
        });

        for (SnoozeDispatch d : dispatches) {
            if (!d.expiredOrInactive()) {
                realtimePublisher.onAlarmTriggered(d.message(), Set.of(d.targetUserId()));
            }
            if (d.message().groupId() != null && !d.groupMemberIds().isEmpty()) {
                realtimePublisher.onAlarmStateChanged(
                        d.message().firingId(),
                        d.message().eventId(),
                        d.message().occurrenceStart(),
                        d.message().teamRoster(),
                        d.groupMemberIds());
            }
        }
        return dispatches.size();
    }

    private Long loadEventCreatorId(java.sql.Connection conn, Long eventId) throws SQLException {
        try (java.sql.PreparedStatement ps = conn.prepareStatement("SELECT created_by FROM events WHERE id = ?")) {
            ps.setLong(1, eventId);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private List<AlarmRecipientState> enrichOnline(List<AlarmRecipientState> roster) {
        if (roster == null || roster.isEmpty() || sessionRegistry == null) {
            return roster != null ? roster : List.of();
        }
        List<Long> ids = roster.stream().map(AlarmRecipientState::getUserId).toList();
        Set<Long> onlineIds = sessionRegistry.getOnlineUserIds(ids);
        for (AlarmRecipientState item : roster) {
            item.setOnline(onlineIds.contains(item.getUserId()));
        }
        return roster;
    }

    private static String buildReminderMessage(EventReminder r) {
        String scope = (r.getGroupId() == null)
                ? "Lịch cá nhân"
                : ("Nhóm " + (r.getGroupName() != null ? r.getGroupName() : "#" + r.getGroupId()));
        String startText = (r.getEventStartTime() != null)
                ? r.getEventStartTime().atZoneSameInstant(VN_ZONE).format(TIME_FMT)
                : "";
        return String.format("[%s] Sự kiện \"%s\" bắt đầu lúc %s (nhắc trước %d phút).",
                scope,
                r.getEventTitle() != null ? r.getEventTitle() : "Sự kiện",
                startText,
                r.getRemindBeforeMinutes());
    }
}
