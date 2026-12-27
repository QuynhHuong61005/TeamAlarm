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
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.PermissionGuard;
import com.mycompany.teamalarm.service.ServiceException;
import com.mycompany.teamalarm.service.TaskAlarmService;
import com.mycompany.teamalarm.service.TaskService;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskSchedulerIntegrationTest {

    private static DatabaseManager db;
    private static UserDao userDao;
    private static GroupDao groupDao;
    private static TaskService taskService;
    private static TaskAlarmService taskAlarmService;
    private static ReminderScheduler scheduler;

    private static final List<RealtimePublisher.TaskAlarmTriggerMessage> triggered = new ArrayList<>();
    private static final List<Long> dismissed = new ArrayList<>();
    private static final List<Notification> notifs = new ArrayList<>();

    private User alice;
    private User bob;
    private User dave;
    private Group group;

    @BeforeAll
    static void initAll() {
        db = DatabaseManager.getInstance();
        userDao = new UserDao(db);
        groupDao = new GroupDao(db);
        EventDao eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notifDao = new NotificationDao(db);
        AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);
        MeetingPollDao pollDao = new MeetingPollDao(db);
        TaskDao taskDao = new TaskDao(db);
        TaskReminderDao taskReminderDao = new TaskReminderDao(db);
        TaskAlarmDao taskAlarmDao = new TaskAlarmDao(db);
        PermissionGuard guard = new PermissionGuard(groupDao);

        RealtimePublisher publisher = new RealtimePublisher() {
            @Override
            public void onNotificationsCreated(List<Notification> notifications) {
                notifs.addAll(notifications);
            }

            @Override
            public void onEventChanged(String changeType, Event event, Set<Long> targetUserIds) {
            }

            @Override
            public void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds) {
            }

            @Override
            public void onTaskAlarmTriggered(TaskAlarmTriggerMessage alarm, Set<Long> targetUserIds) {
                triggered.add(alarm);
            }

            @Override
            public void onTaskAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
                dismissed.add(firingId);
            }
        };

        taskService = new TaskService(db, taskDao, taskReminderDao, taskAlarmDao, eventDao,
                participantDao, reminderDao, groupDao, notifDao, guard, publisher);
        taskAlarmService = new TaskAlarmService(db, taskAlarmDao, taskDao, taskReminderDao, groupDao,
                userDao, notifDao, guard, publisher, null);
        scheduler = new ReminderScheduler(db, eventDao, reminderDao, participantDao, groupDao,
                notifDao, publisher, null, alarmFiringDao, pollDao, null, 5, 50, 60);
    }

    @BeforeEach
    void reset() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        triggered.clear();
        dismissed.clear();
        notifs.clear();
        alice = userDao.findByUsername("alice").orElseThrow();
        bob = userDao.findByUsername("bob").orElseThrow();
        dave = userDao.findByUsername("dave").orElseThrow();
        group = groupDao.findGroupsByUserId(alice.getId()).get(0);
    }

    @Test
    void dueTaskReminderTriggersAlarmAndCompleteFromAlarmMarksDone() throws SQLException {
        Task t = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, bob.getId(), "Nhắc deadline test", null,
                TaskPriority.HIGH, OffsetDateTime.now().plusMinutes(10),
                List.of(new TaskReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)), null));

        // Force remind_at to the past so scheduler picks it up
        try (var conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE task_reminders SET remind_at = NOW() - INTERVAL '1 minute', status = 'PENDING' WHERE task_id = ?")) {
            ps.setLong(1, t.getId());
            ps.executeUpdate();
        }

        int processed = scheduler.runTaskReminderScanCycle();
        assertEquals(1, processed);
        assertEquals(1, triggered.size());
        assertEquals("REMINDER", triggered.get(0).triggerKind());

        // Bob completes directly from alarm modal
        Long firingId = triggered.get(0).firingId();
        Task done = taskAlarmService.completeFromAlarm(bob.getId(), firingId);
        assertEquals(TaskStatus.DONE, done.getStatus());
        assertTrue(dismissed.contains(firingId));
    }

    @Test
    void overdueFiresOnceAndDoesNotRefireWhenReopenedWithPastDueAt() throws SQLException {
        Task t = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, dave.getId(), "Overdue test", null,
                TaskPriority.URGENT, OffsetDateTime.now().minusMinutes(30), List.of(), null));

        int first = scheduler.runTaskOverdueScanCycle();
        assertEquals(1, first);
        assertTrue(triggered.stream().anyMatch(m -> m.taskId().equals(t.getId()) && "OVERDUE".equals(m.triggerKind())));

        // Second scan must NOT re-fire
        triggered.clear();
        assertEquals(0, scheduler.runTaskOverdueScanCycle());

        // Complete then reopen while due_at is still in past -> still must NOT re-fire OVERDUE
        Task afterOverdue = taskService.getTaskDetail(alice.getId(), t.getId());
        Task done = taskService.updateStatus(alice.getId(), t.getId(), afterOverdue.getVersion(), TaskStatus.DONE);
        taskService.updateStatus(alice.getId(), t.getId(), done.getVersion(), TaskStatus.TODO);
        assertEquals(0, scheduler.runTaskOverdueScanCycle());
    }

    @Test
    void pingEnforcesGlobal60sCooldownAndUnassignedRecipients() {
        Task bobTask = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, bob.getId(), "Ping cooldown task", null,
                TaskPriority.MEDIUM, null, null, null));

        // Alice pings Bob
        TaskAlarmService.PingResult first = taskAlarmService.pingTask(alice.getId(), bobTask.getId());
        assertEquals(List.of(bob.getId()), first.pingedUserIds());
        assertEquals(60L, first.cooldownSeconds());

        // Immediate second ping must hit RATE_LIMITED
        ServiceException ex = assertThrows(ServiceException.class, () ->
                taskAlarmService.pingTask(alice.getId(), bobTask.getId()));
        assertEquals(ErrorCode.RATE_LIMITED, ex.getCode());

        // Unassigned task ping by Bob (ADMIN) notifies Alice (creator+OWNER) excluding Bob
        Task unassigned = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, null, "Unassigned ping", null,
                TaskPriority.HIGH, null, null, null));
        TaskAlarmService.PingResult uRes = taskAlarmService.pingTask(bob.getId(), unassigned.getId());
        assertTrue(uRes.pingedUserIds().contains(alice.getId()));
        assertFalse(uRes.pingedUserIds().contains(bob.getId()));
    }
}
