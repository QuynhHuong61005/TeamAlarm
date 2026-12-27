package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.GroupRoleDao;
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
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.Task;
import com.mycompany.teamalarm.model.TaskPriority;
import com.mycompany.teamalarm.model.TaskStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskIntegrationTest {

    private static DatabaseManager db;
    private static UserDao userDao;
    private static GroupDao groupDao;
    private static EventDao eventDao;
    private static TaskDao taskDao;
    private static TaskService taskService;
    private static EventService eventService;
    private static GroupService groupService;

    private static final List<String> taskChangeEvents = new ArrayList<>();
    private static final List<Long> dismissedTaskFirings = new ArrayList<>();

    private User alice;
    private User bob;
    private User carol;
    private User dave;
    private Group group;

    @BeforeAll
    static void initAll() throws SQLException {
        db = DatabaseManager.getInstance();
        userDao = new UserDao(db);
        GroupRoleDao roleDao = new GroupRoleDao(db);
        groupDao = new GroupDao(db);
        GroupInvitationDao invDao = new GroupInvitationDao(db);
        eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notifDao = new NotificationDao(db);
        AlarmFiringDao alarmFiringDao = new AlarmFiringDao(db);
        MeetingPollDao pollDao = new MeetingPollDao(db);
        taskDao = new TaskDao(db);
        TaskReminderDao taskReminderDao = new TaskReminderDao(db);
        TaskAlarmDao taskAlarmDao = new TaskAlarmDao(db);
        PermissionGuard guard = new PermissionGuard(groupDao);

        RealtimePublisher publisher = new RealtimePublisher() {
            @Override
            public void onNotificationsCreated(List<Notification> notifications) {
            }

            @Override
            public void onEventChanged(String changeType, Event event, Set<Long> targetUserIds) {
            }

            @Override
            public void onGroupChanged(String changeType, Long groupId, Set<Long> targetUserIds) {
            }

            @Override
            public void onTaskChanged(String changeType, Task task, Long taskId, Long groupId, Long eventId, Set<Long> targetUserIds) {
                taskChangeEvents.add(changeType + ":" + taskId);
            }

            @Override
            public void onTaskAlarmDismissed(Long firingId, String reason, OffsetDateTime snoozeUntil, Set<Long> targetUserIds) {
                dismissedTaskFirings.add(firingId);
            }
        };

        groupService = new GroupService(db, userDao, roleDao, groupDao, invDao, participantDao,
                notifDao, guard, publisher, alarmFiringDao, pollDao, null);
        eventService = new EventService(db, eventDao, participantDao, reminderDao, groupDao,
                notifDao, guard, publisher, alarmFiringDao, null);
        taskService = new TaskService(db, taskDao, taskReminderDao, taskAlarmDao, eventDao,
                participantDao, reminderDao, groupDao, notifDao, guard, publisher);
    }

    @BeforeEach
    void reset() throws SQLException {
        DatabaseInitializer.initialize(db, true, true);
        taskChangeEvents.clear();
        dismissedTaskFirings.clear();
        alice = userDao.findByUsername("alice").orElseThrow();
        bob = userDao.findByUsername("bob").orElseThrow();
        carol = userDao.findByUsername("carol").orElseThrow();
        dave = userDao.findByUsername("dave").orElseThrow();
        group = groupService.getMyGroups(alice.getId()).get(0);
    }

    @Test
    void viewerAssigneeCanUpdateStatusAndToggleChecklistButCannotEditMetaOrCancel() {
        Task created = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, dave.getId(), "Task cho Dave", "Desc",
                TaskPriority.HIGH, OffsetDateTime.now().plusHours(4), null, List.of("Bước 1")));

        // VIEWER assignee can update status -> IN_PROGRESS
        Task inProg = taskService.updateStatus(dave.getId(), created.getId(), created.getVersion(), TaskStatus.IN_PROGRESS);
        assertEquals(TaskStatus.IN_PROGRESS, inProg.getStatus());

        // VIEWER assignee CANNOT cancel
        assertThrows(ServiceException.class, () ->
                taskService.updateStatus(dave.getId(), inProg.getId(), inProg.getVersion(), TaskStatus.CANCELLED));

        // VIEWER assignee CANNOT edit title
        assertThrows(ServiceException.class, () ->
                taskService.updateTask(dave.getId(), new TaskService.UpdateTaskRequest(
                        inProg.getId(), inProg.getVersion(), "Hack", null, false,
                        null, null, null, false, null, false, null, false)));

        // VIEWER assignee CANNOT add checklist item
        assertThrows(ServiceException.class, () ->
                taskService.addChecklistItem(dave.getId(), inProg.getId(), "Extra"));

        // VIEWER assignee CAN toggle checklist item
        Long itemId = created.getChecklistItems().get(0).getId();
        var res = taskService.updateChecklistItem(dave.getId(), inProg.getId(), itemId, null, true, null);
        assertTrue(res.item().isCompleted());
        assertTrue(res.allCompleted());
    }

    @Test
    void optimisticLockConflictAndUnassignedClaimWork() {
        Task unassigned = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, null, "Chưa phân công", null,
                TaskPriority.MEDIUM, OffsetDateTime.now().plusDays(1), null, null));
        assertNull(unassigned.getAssigneeId());

        // VIEWER cannot claim
        assertThrows(ServiceException.class, () ->
                taskService.claimTask(dave.getId(), unassigned.getId(), unassigned.getVersion()));

        // EDITOR (carol) can claim
        Task claimed = taskService.claimTask(carol.getId(), unassigned.getId(), unassigned.getVersion());
        assertEquals(carol.getId(), claimed.getAssigneeId());

        // Stale version fails with VERSION_CONFLICT
        ServiceException ex = assertThrows(ServiceException.class, () ->
                taskService.updateTask(alice.getId(), new TaskService.UpdateTaskRequest(
                        claimed.getId(), unassigned.getVersion(), "Stale", null, false,
                        null, null, null, false, null, false, null, false)));
        assertEquals(ErrorCode.VERSION_CONFLICT, ex.getCode());
    }

    @Test
    void personalTimeblockOnGroupTaskIsMaskedFromOthersAndUnlinkedWhenMemberLeaves() {
        Task daveTask = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), null, dave.getId(), "Dave Focus Task", "Private schedule",
                TaskPriority.HIGH, OffsetDateTime.now().plusDays(1), null, null));

        // VIEWER assignee can create personal time-block
        TaskService.TimeblockResult tb = taskService.createTimeblock(dave.getId(), new TaskService.TimeblockRequest(
                daveTask.getId(),
                OffsetDateTime.now().plusHours(2),
                OffsetDateTime.now().plusHours(3),
                "PERSONAL",
                "Khối làm việc bí mật của Dave",
                "#EF4444",
                null));
        assertNotNull(tb.event().getId());
        assertEquals(daveTask.getId(), tb.event().getLinkedTaskId());

        // Alice (OWNER) viewing Dave's task sees hasPrivateTimeblock=true and scheduledEvent=null
        Task viewedByAlice = taskService.getTaskDetail(alice.getId(), daveTask.getId());
        assertTrue(viewedByAlice.isHasPrivateTimeblock());
        assertNull(viewedByAlice.getScheduledEvent());

        // Alice CANNOT manually unlink Dave's personal time-block
        assertThrows(ServiceException.class, () ->
                taskService.unlinkTimeblock(alice.getId(), daveTask.getId()));

        // When Dave leaves group: task becomes unassigned & personal timeblock unlinked, personal Event remains!
        groupService.leaveGroup(dave.getId(), group.getId());

        Task afterLeave = taskService.getTaskDetail(alice.getId(), daveTask.getId());
        assertNull(afterLeave.getAssigneeId());
        assertNull(afterLeave.getScheduledEventId());
        assertFalse(afterLeave.isHasPrivateTimeblock());

        // Dave's personal Event still exists on Dave's calendar
        assertNotNull(eventService.getEventDetail(dave.getId(), tb.event().getId()));
    }

    @Test
    void hardDeletingSourceEventKeepsActionItemTaskIntact() {
        Event grpEv = eventService.createEvent(alice.getId(), new EventService.CreateEventRequest(
                group.getId(), "Họp demo", null, null, "#2563EB",
                OffsetDateTime.now().plusHours(5), OffsetDateTime.now().plusHours(6), null));

        Task actionItem = taskService.createTask(alice.getId(), new TaskService.CreateTaskRequest(
                group.getId(), grpEv.getId(), bob.getId(), "Action item bền vững", null,
                TaskPriority.LOW, OffsetDateTime.now().plusDays(1), null, null));
        assertEquals(grpEv.getId(), actionItem.getEventId());

        Event cancelled = eventService.cancelEvent(alice.getId(), grpEv.getId(), grpEv.getVersion());
        // Cancelling keeps event_id link
        assertEquals(grpEv.getId(), taskService.getTaskDetail(alice.getId(), actionItem.getId()).getEventId());

        taskChangeEvents.clear();
        eventService.hardDeleteEvent(alice.getId(), cancelled.getId());

        // Hard-deleting sets event_id = NULL, keeps Task intact, and emits TASK_CHANGED
        Task kept = taskService.getTaskDetail(alice.getId(), actionItem.getId());
        assertNotNull(kept);
        assertNull(kept.getEventId());
        assertTrue(taskChangeEvents.stream().anyMatch(e -> e.equals("UPDATED:" + actionItem.getId())));
    }
}
