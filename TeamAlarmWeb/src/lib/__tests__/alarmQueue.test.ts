import { beforeEach, describe, expect, it } from 'vitest';
import { useAppStore } from '../../store/useAppStore';
import type { AlarmRecipientItem, ReminderTriggeredPayload } from '../../types/api';

function makeAlarm(overrides: Partial<ReminderTriggeredPayload>): ReminderTriggeredPayload {
  return {
    firingId: 100,
    reminderId: 1,
    eventId: 10,
    remindBeforeMinutes: 15,
    eventTitle: 'Họp nhóm',
    eventStartTime: '2026-12-27T14:00:00+07:00',
    eventEndTime: '2026-12-27T15:00:00+07:00',
    occurrenceStart: '2026-12-27T14:00:00+07:00',
    occurrenceEnd: '2026-12-27T15:00:00+07:00',
    groupId: 5,
    groupName: 'Đồ án Mạng',
    triggerReason: 'SCHEDULED',
    teamRoster: [],
    ...overrides,
  };
}

const sampleRoster: AlarmRecipientItem[] = [
  {
    firingId: 102,
    userId: 1,
    username: 'alice',
    fullName: 'Alice',
    state: 'ACKED',
    snoozeCount: 0,
    pingCount: 0,
    online: true,
  },
  {
    firingId: 102,
    userId: 2,
    username: 'bob',
    fullName: 'Bob',
    state: 'PENDING',
    snoozeCount: 0,
    pingCount: 1,
    online: true,
  },
];

describe('useAppStore alarm queue', () => {
  beforeEach(() => {
    useAppStore.getState().clearWorkspace();
  });

  it('queues multiple distinct firingIds and promotes next on dismiss', () => {
    const st = useAppStore.getState();
    st.enqueueOrUpdateAlarm(makeAlarm({ firingId: 101, eventTitle: 'First' }));
    st.enqueueOrUpdateAlarm(makeAlarm({ firingId: 102, eventTitle: 'Second' }));

    expect(useAppStore.getState().activeAlarms).toHaveLength(2);
    expect(useAppStore.getState().activeAlarm?.firingId).toBe(101);

    useAppStore.getState().dismissAlarmByFiringId(101);
    expect(useAppStore.getState().activeAlarms).toHaveLength(1);
    expect(useAppStore.getState().activeAlarm?.firingId).toBe(102);
  });

  it('deduplicates duplicate firingId in-place and promotes PING to front', () => {
    const st = useAppStore.getState();
    st.enqueueOrUpdateAlarm(makeAlarm({ firingId: 101, eventTitle: 'First' }));
    st.enqueueOrUpdateAlarm(makeAlarm({ firingId: 102, eventTitle: 'Second' }));

    useAppStore.getState().enqueueOrUpdateAlarm(
      makeAlarm({
        firingId: 102,
        eventTitle: 'Second',
        triggerReason: 'PING',
        pingedByFullName: 'Alice',
        teamRoster: sampleRoster,
      }),
    );

    const after = useAppStore.getState();
    expect(after.activeAlarms).toHaveLength(2);
    expect(after.activeAlarm?.firingId).toBe(102);
    expect(after.activeAlarm?.triggerReason).toBe('PING');
    expect(after.activeAlarm?.pingedByFullName).toBe('Alice');
    expect((after.activeAlarm as ReminderTriggeredPayload)?.teamRoster).toEqual(sampleRoster);
  });

  it('updates both activeAlarms teamRoster and eventAlarmRosters map', () => {
    useAppStore.getState().enqueueOrUpdateAlarm(makeAlarm({ firingId: 102, teamRoster: [] }));
    useAppStore.getState().updateAlarmRoster(102, sampleRoster);

    const after = useAppStore.getState();
    expect((after.activeAlarm as ReminderTriggeredPayload)?.teamRoster).toEqual(sampleRoster);
    expect(after.eventAlarmRosters.get(102)).toEqual(sampleRoster);
  });

  it('clears activeAlarms and activeAlarm on clearWorkspace', () => {
    useAppStore.getState().enqueueCatchUpAlarms([
      makeAlarm({ firingId: 201, triggerReason: 'CATCH_UP' }),
    ]);
    expect(useAppStore.getState().activeAlarms).toHaveLength(1);

    useAppStore.getState().clearWorkspace();
    expect(useAppStore.getState().activeAlarms).toEqual([]);
    expect(useAppStore.getState().activeAlarm).toBeNull();
  });

  it('preserves existing PING triggerReason and pingedByFullName when CATCH_UP arrives', () => {
    useAppStore.getState().enqueueOrUpdateAlarm(
      makeAlarm({
        firingId: 300,
        triggerReason: 'PING',
        pingedByFullName: 'Alice Ping',
      }),
    );

    useAppStore.getState().enqueueOrUpdateAlarm(
      makeAlarm({
        firingId: 300,
        triggerReason: 'CATCH_UP',
        pingedByFullName: null,
      }),
    );

    const active = useAppStore.getState().activeAlarm;
    expect(active?.triggerReason).toBe('PING');
    expect(active?.pingedByFullName).toBe('Alice Ping');
  });
});
