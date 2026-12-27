import { describe, expect, it } from 'vitest';
import {
  buildRruleFromConfig,
  formatRecurrenceSummaryVN,
  getEventKey,
  parseRruleToConfig,
} from '../recurrence';

describe('recurrence helpers', () => {
  it('round-trips weekly BYDAY + COUNT rules', () => {
    const rrule = 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR;COUNT=8';
    const parsed = parseRruleToConfig(rrule);
    expect(parsed.freq).toBe('WEEKLY');
    expect(parsed.interval).toBe(2);
    expect(parsed.byDays).toEqual(['MO', 'WE', 'FR']);
    expect(parsed.endMode).toBe('COUNT');
    expect(parsed.count).toBe(8);
    expect(buildRruleFromConfig(parsed)).toBe(rrule);
  });

  it('builds null for NONE frequency', () => {
    expect(
      buildRruleFromConfig({
        freq: 'NONE',
        interval: 1,
        byDays: [],
        endMode: 'NEVER',
        count: 10,
        untilDate: '2026-12-31',
      }),
    ).toBeNull();
  });

  it('formats Vietnamese summaries', () => {
    expect(formatRecurrenceSummaryVN(null)).toBe('Không lặp lại');
    expect(formatRecurrenceSummaryVN('FREQ=DAILY')).toBe('Hàng ngày');
    expect(formatRecurrenceSummaryVN('FREQ=WEEKLY;BYDAY=MO,FR;COUNT=5')).toBe(
      'Hàng tuần (T2, T6) • 5 lần',
    );
    expect(formatRecurrenceSummaryVN('FREQ=MONTHLY;INTERVAL=2')).toBe('Mỗi 2 tháng');
  });

  it('resolves unique occurrence keys for virtual events', () => {
    expect(getEventKey({ id: 10, occurrenceKey: '10:1766700000000' })).toBe('10:1766700000000');
    expect(getEventKey({ id: 10, occurrenceKey: null })).toBe('10');
  });
});
