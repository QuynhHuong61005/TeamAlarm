import { describe, expect, it } from 'vitest';
import {
  computeMovedRange,
  computeResizedEnd,
  getVisibleRange,
  layoutOverlappingEvents,
  snapMinutesTo15,
} from '../calendarLayout';
import type { CalendarEvent } from '../../types/api';

function makeEvent(id: number, startIso: string, endIso: string): CalendarEvent {
  return {
    id,
    createdBy: 1,
    title: `Event ${id}`,
    color: '#2563EB',
    startTime: startIso,
    endTime: endIso,
    status: 'SCHEDULED',
    version: 1,
  };
}

describe('calendarLayout', () => {
  it('layouts non-overlapping events at full width', () => {
    const day = new Date(2026, 11, 26); // 2026-12-26
    const e1 = makeEvent(1, '2026-12-26T08:00:00+07:00', '2026-12-26T09:00:00+07:00');
    const e2 = makeEvent(2, '2026-12-26T10:00:00+07:00', '2026-12-26T11:30:00+07:00');

    const positioned = layoutOverlappingEvents([e1, e2], day);
    expect(positioned).toHaveLength(2);
    expect(positioned[0].column).toBe(0);
    expect(positioned[0].totalColumns).toBe(1);
    expect(positioned[1].column).toBe(0);
    expect(positioned[1].totalColumns).toBe(1);
    expect(positioned[0].topPct).toBeCloseTo((8 / 24) * 100, 2);
    expect(positioned[1].heightPct).toBeCloseTo((1.5 / 24) * 100, 2);
  });

  it('layouts two and three overlapping events into clean columns', () => {
    const day = new Date(2026, 11, 26);
    const e1 = makeEvent(1, '2026-12-26T09:00:00+07:00', '2026-12-26T11:00:00+07:00');
    const e2 = makeEvent(2, '2026-12-26T09:30:00+07:00', '2026-12-26T10:30:00+07:00');
    const e3 = makeEvent(3, '2026-12-26T10:00:00+07:00', '2026-12-26T12:00:00+07:00');

    const positioned = layoutOverlappingEvents([e1, e2, e3], day);
    expect(positioned).toHaveLength(3);
    expect(positioned.every((p) => p.totalColumns === 3)).toBe(true);
    expect(new Set(positioned.map((p) => p.column))).toEqual(new Set([0, 1, 2]));
  });

  it('snaps minutes to 15-minute increments', () => {
    expect(snapMinutesTo15(7)).toBe(0);
    expect(snapMinutesTo15(8)).toBe(15);
    expect(snapMinutesTo15(22)).toBe(15);
    expect(snapMinutesTo15(23)).toBe(30);
    expect(snapMinutesTo15(58)).toBe(60);
  });

  it('computeMovedRange preserves duration across day boundary', () => {
    const start = '2026-12-26T22:00:00+07:00';
    const end = '2026-12-26T23:30:00+07:00';
    const moved = computeMovedRange(start, end, 1, 180); // +1 day +3h
    expect(moved.endTime.getTime() - moved.startTime.getTime()).toBe(90 * 60 * 1000);
    expect(moved.startTime.getDate()).toBe(28);
    expect(moved.startTime.getHours()).toBe(1);
  });

  it('computeResizedEnd enforces minimum 15-minute duration', () => {
    const start = '2026-12-26T10:00:00+07:00';
    const tooShort = computeResizedEnd(start, 9 * 60 + 30);
    expect(tooShort.getTime() - new Date(start).getTime()).toBe(15 * 60 * 1000);

    const longer = computeResizedEnd(start, 11 * 60 + 45);
    expect(longer.getHours()).toBe(11);
    expect(longer.getMinutes()).toBe(45);
  });

  it('computes visible range for day, week, month, and agenda views', () => {
    const anchor = new Date(2026, 11, 26); // Saturday Dec 26, 2026
    const dayRange = getVisibleRange('day', anchor);
    expect(dayRange.to.getTime() - dayRange.from.getTime()).toBe(24 * 60 * 60 * 1000);

    const weekRange = getVisibleRange('week', anchor);
    expect(weekRange.from.getDay()).toBe(1); // Monday
    expect(weekRange.to.getTime() - weekRange.from.getTime()).toBe(7 * 24 * 60 * 60 * 1000);

    const monthRange = getVisibleRange('month', anchor);
    expect(monthRange.to.getTime() - monthRange.from.getTime()).toBeGreaterThanOrEqual(35 * 24 * 60 * 60 * 1000);

    const agendaRange = getVisibleRange('agenda', anchor);
    expect(agendaRange.to.getTime() - agendaRange.from.getTime()).toBe(30 * 24 * 60 * 60 * 1000);
  });
});
