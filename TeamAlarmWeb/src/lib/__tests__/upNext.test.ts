import { describe, expect, it } from 'vitest';
import { formatCountdownClock, formatCountdownShort, selectUpNextEvent } from '../upNext';
import type { CalendarEvent } from '../../types/api';

function makeEvent(overrides: Partial<CalendarEvent>): CalendarEvent {
  return {
    id: 1,
    createdBy: 1,
    title: 'Meeting',
    color: '#2563EB',
    startTime: '2026-12-27T10:00:00+07:00',
    endTime: '2026-12-27T11:00:00+07:00',
    status: 'SCHEDULED',
    version: 1,
    ...overrides,
  };
}

describe('selectUpNextEvent', () => {
  const now = new Date('2026-12-27T09:52:00+07:00');

  it('ignores cancelled, declined, ended, and events beyond 24h', () => {
    const events = [
      makeEvent({ id: 1, status: 'CANCELLED', startTime: '2026-12-27T10:00:00+07:00' }),
      makeEvent({ id: 2, currentUserRsvp: 'DECLINED', startTime: '2026-12-27T10:00:00+07:00' }),
      makeEvent({
        id: 3,
        startTime: '2026-12-27T08:00:00+07:00',
        endTime: '2026-12-27T09:00:00+07:00',
      }),
      makeEvent({
        id: 4,
        startTime: '2026-12-28T11:00:00+07:00',
        endTime: '2026-12-28T12:00:00+07:00',
      }),
    ];
    expect(selectUpNextEvent(events, now)).toBeNull();
  });

  it('marks imminent within 15m and shows Join button within 10m when link exists', () => {
    const res = selectUpNextEvent(
      [
        makeEvent({
          id: 10,
          title: 'Standup',
          meetingUrl: 'https://meet.google.com/abc-defg-hij',
          startTime: '2026-12-27T10:00:00+07:00',
          endTime: '2026-12-27T10:30:00+07:00',
        }),
      ],
      now,
    );
    expect(res?.status).toBe('IMMINENT');
    expect(res?.showJoinButton).toBe(true);
    expect(res?.meetingLink?.label).toBe('Google Meet');
  });

  it('prefers live event ending earliest over upcoming events', () => {
    const res = selectUpNextEvent(
      [
        makeEvent({
          id: 11,
          startTime: '2026-12-27T09:00:00+07:00',
          endTime: '2026-12-27T12:00:00+07:00',
        }),
        makeEvent({
          id: 12,
          startTime: '2026-12-27T09:30:00+07:00',
          endTime: '2026-12-27T10:15:00+07:00',
        }),
        makeEvent({
          id: 13,
          startTime: '2026-12-27T10:00:00+07:00',
          endTime: '2026-12-27T10:30:00+07:00',
        }),
      ],
      now,
    );
    expect(res?.status).toBe('LIVE');
    expect(res?.event.id).toBe(12);
  });

  it('formats short and clock countdowns cleanly', () => {
    expect(formatCountdownShort(45_000)).toBe('45s');
    expect(formatCountdownShort(8 * 60_000 + 5_000)).toBe('8:05');
    expect(formatCountdownShort(25 * 60_000)).toBe('25p');
    expect(formatCountdownShort(135 * 60_000)).toBe('2g 15p');
    expect(formatCountdownClock(125_000)).toBe('02:05');
    expect(formatCountdownClock(3661_000)).toBe('1:01:01');
  });
});
