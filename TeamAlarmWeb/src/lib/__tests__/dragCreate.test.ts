import { describe, expect, it } from 'vitest';
import { computeDragCreateRange } from '../dragCreate';

describe('computeDragCreateRange', () => {
  const day = new Date(2026, 11, 27, 0, 0, 0);

  it('snaps downward drag to 15-minute increments', () => {
    const res = computeDragCreateRange(day, 9 * 60 + 4, 10 * 60 + 26);
    expect(res.startMinutes).toBe(9 * 60);
    expect(res.endMinutes).toBe(10 * 60 + 30);
    expect(res.start.getHours()).toBe(9);
    expect(res.end.getHours()).toBe(10);
    expect(res.end.getMinutes()).toBe(30);
  });

  it('supports upward drag cleanly', () => {
    const res = computeDragCreateRange(day, 14 * 60, 12 * 60 + 32);
    expect(res.startMinutes).toBe(12 * 60 + 30);
    expect(res.endMinutes).toBe(14 * 60);
  });

  it('enforces minimum 15-minute range within day bounds', () => {
    const zero = computeDragCreateRange(day, 10 * 60, 10 * 60 + 3);
    expect(zero.endMinutes - zero.startMinutes).toBe(15);

    const endOfDay = computeDragCreateRange(day, 1438, 1445);
    expect(endOfDay.startMinutes).toBe(1425);
    expect(endOfDay.endMinutes).toBe(1440);
  });
});
