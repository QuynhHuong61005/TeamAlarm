package com.mycompany.teamalarm.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInvitationDao;
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseInitializer;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MeetingUrlIntegrationTest {

    private DatabaseManager db;
    private UserDao userDao;
    private EventService eventService;
    private MeetingPollService pollService;
    private AlarmFiringDao alarmFiringDao;
    private GroupDao groupDao;

    @BeforeEach
    void setUp() throws SQLException {
        db = DatabaseManager.getInstance();
        DatabaseInitializer.initialize(db, true, true);
        userDao = new UserDao(db);
        groupDao = new GroupDao(db);
        EventDao eventDao = new EventDao(db);
        EventParticipantDao participantDao = new EventParticipantDao(db);
        EventReminderDao reminderDao = new EventReminderDao(db);
        NotificationDao notificationDao = new NotificationDao(db);
        MeetingPollDao pollDao = new MeetingPollDao(db);
        alarmFiringDao = new AlarmFiringDao(db);
        PermissionGuard guard = new PermissionGuard(groupDao);

        eventService = new EventService(
                db, eventDao, participantDao, reminderDao, groupDao, notificationDao,
                guard, NoOpRealtimePublisher.INSTANCE, alarmFiringDao);
        pollService = new MeetingPollService(
                db, pollDao, eventDao, participantDao, reminderDao, groupDao, notificationDao,
                guard, NoOpRealtimePublisher.INSTANCE);
    }

    @Test
    void eventCreatePreserveOnOmitClearOnEmptyAndRejectUnsafe() throws SQLException {
        User alice = userDao.findByUsername("alice").orElseThrow();
        OffsetDateTime start = OffsetDateTime.now().plusHours(2);
        OffsetDateTime end = start.plusHours(1);

        ServiceException bad = assertThrows(ServiceException.class, () -> eventService.createEvent(
                alice.getId(),
                new EventService.CreateEventRequest(
                        null, "Bad URL", null, null, "#2563EB", start, end,
                        List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)),
                        null, null, "javascript:alert(1)")));
        assertEquals(ErrorCode.VALIDATION_ERROR, bad.getCode());

        Event created = eventService.createEvent(
                alice.getId(),
                new EventService.CreateEventRequest(
                        null, "Sync", "Agenda", "Online", "#2563EB", start, end,
                        List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET)),
                        null, null, "  https://meet.google.com/abc-defg-hij  "));
        assertEquals("https://meet.google.com/abc-defg-hij", created.getMeetingUrl());

        // Omit meetingUrl (null) => must preserve existing link (e.g., drag-and-drop move)
        Event moved = eventService.updateEvent(
                alice.getId(),
                new EventService.UpdateEventRequest(
                        created.getId(), created.getVersion(), "Sync Moved", "Agenda", "Online", "#2563EB",
                        start.plusHours(1), end.plusHours(1), EventStatus.SCHEDULED, null,
                        null, null, null, null, null));
        assertEquals("https://meet.google.com/abc-defg-hij", moved.getMeetingUrl());

        // Verify AlarmFiringDao joins event_meeting_url
        AlarmFiring saved = db.inTransaction(conn -> {
            AlarmFiring af = new AlarmFiring();
            af.setEventId(moved.getId());
            af.setOccurrenceStart(moved.getStartTime());
            af.setOccurrenceEnd(moved.getEndTime());
            af.setRemindBeforeMinutes(15);
            af.setStatus(AlarmFiringStatus.ACTIVE);
            AlarmFiring inserted = alarmFiringDao.insertFiring(conn, af);
            return alarmFiringDao.findFiringWithEvent(conn, inserted.getId()).orElseThrow();
        });
        assertEquals("https://meet.google.com/abc-defg-hij", saved.getEventMeetingUrl());

        // Explicit empty string => must clear to null
        Event cleared = eventService.updateEvent(
                alice.getId(),
                new EventService.UpdateEventRequest(
                        moved.getId(), moved.getVersion(), "Sync Cleared", "Agenda", "Online", "#2563EB",
                        start.plusHours(1), end.plusHours(1), EventStatus.SCHEDULED, null,
                        null, null, null, null, ""));
        assertNull(cleared.getMeetingUrl());
    }

    @Test
    void pollCreateAndFinalizeCopiesAndAllowsOverridingMeetingUrl() throws SQLException {
        User alice = userDao.findByUsername("alice").orElseThrow();
        Group group = groupDao.findGroupsByUserId(alice.getId()).get(0);
        OffsetDateTime slotStart = OffsetDateTime.now().plusDays(1);
        OffsetDateTime slotEnd = slotStart.plusHours(1);

        MeetingPoll poll = pollService.createPoll(
                alice.getId(),
                new MeetingPollService.CreatePollRequest(
                        group.getId(), "Design Review", "Review spec", "Online", "#2563EB", 60, null,
                        List.of(
                                new MeetingPollService.TimeSlotInput(slotStart, slotEnd),
                                new MeetingPollService.TimeSlotInput(slotStart.plusHours(1), slotEnd.plusHours(1))),
                        "https://zoom.us/j/123456789"));
        assertEquals("https://zoom.us/j/123456789", poll.getMeetingUrl());

        // Finalize without passing meetingUrl => copies from poll
        MeetingPollService.FinalizePollResult finalized = pollService.finalizePoll(
                alice.getId(),
                new MeetingPollService.FinalizePollRequest(
                        poll.getId(), poll.getOptions().get(0).getId(), null, null, null, null, null, null));
        assertEquals("https://zoom.us/j/123456789", finalized.event().getMeetingUrl());

        // Create second poll without link, override on finalize
        MeetingPoll poll2 = pollService.createPoll(
                alice.getId(),
                new MeetingPollService.CreatePollRequest(
                        group.getId(), "Retro", null, null, "#10B981", 60, null,
                        List.of(
                                new MeetingPollService.TimeSlotInput(slotStart.plusHours(2), slotEnd.plusHours(2)),
                                new MeetingPollService.TimeSlotInput(slotStart.plusHours(3), slotEnd.plusHours(3))),
                        null));
        assertNull(poll2.getMeetingUrl());

        MeetingPollService.FinalizePollResult finalized2 = pollService.finalizePoll(
                alice.getId(),
                new MeetingPollService.FinalizePollRequest(
                        poll2.getId(), poll2.getOptions().get(0).getId(), null, null, null, null, null,
                        "https://teams.microsoft.com/l/meetup-join/123"));
        assertEquals("https://teams.microsoft.com/l/meetup-join/123", finalized2.event().getMeetingUrl());
        assertTrue(finalized2.poll().getFinalizedEventId().equals(finalized2.event().getId()));
    }
}
