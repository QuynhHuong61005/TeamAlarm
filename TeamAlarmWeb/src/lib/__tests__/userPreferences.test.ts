import { describe, expect, it } from 'vitest';
import {
  DEFAULT_USER_PREFERENCES,
  isInQuietHours,
  shouldPlayAlarmSound,
  shouldShowNotificationToast,
} from '../userPreferences';

describe('userPreferences quiet hours & filtering', () => {
  it('handles overnight quiet hours (22:00 - 07:00)', () => {
    const prefs = {
      ...DEFAULT_USER_PREFERENCES,
      dndEnabled: true,
      dndStartTime: '22:00',
      dndEndTime: '07:00',
      dndTimezone: 'Asia/Ho_Chi_Minh',
    };
    // 23:30 GMT+7 = 16:30 UTC
    expect(isInQuietHours(prefs, new Date('2026-12-27T16:30:00Z'))).toBe(true);
    // 06:15 GMT+7 = 23:15 UTC prev day
    expect(isInQuietHours(prefs, new Date('2026-12-26T23:15:00Z'))).toBe(true);
    // 12:00 GMT+7 = 05:00 UTC
    expect(isInQuietHours(prefs, new Date('2026-12-27T05:00:00Z'))).toBe(false);
  });

  it('handles daytime quiet hours (12:00 - 13:30)', () => {
    const prefs = {
      ...DEFAULT_USER_PREFERENCES,
      dndEnabled: true,
      dndStartTime: '12:00',
      dndEndTime: '13:30',
      dndTimezone: 'Asia/Ho_Chi_Minh',
    };
    expect(isInQuietHours(prefs, new Date('2026-12-27T05:30:00Z'))).toBe(true);
    expect(isInQuietHours(prefs, new Date('2026-12-27T06:30:00Z'))).toBe(false);
  });

  it('respects dndAllowUrgentPing for alarm sound', () => {
    const nowNight = new Date('2026-12-27T16:30:00Z'); // 23:30 GMT+7
    const allowPing = {
      ...DEFAULT_USER_PREFERENCES,
      dndEnabled: true,
      dndStartTime: '22:00',
      dndEndTime: '07:00',
      dndAllowUrgentPing: true,
    };
    expect(shouldPlayAlarmSound(allowPing, false, nowNight)).toBe(false);
    expect(shouldPlayAlarmSound(allowPing, true, nowNight)).toBe(true);

    const blockAll = { ...allowPing, dndAllowUrgentPing: false };
    expect(shouldPlayAlarmSound(blockAll, true, nowNight)).toBe(false);
  });

  it('filters notification toasts by category', () => {
    const prefs = {
      ...DEFAULT_USER_PREFERENCES,
      notifyPoll: false,
      notifyGroupInvite: true,
      notifyTask: false,
    };
    expect(shouldShowNotificationToast(prefs, 'POLL_CREATED')).toBe(false);
    expect(shouldShowNotificationToast(prefs, 'GROUP_INVITE')).toBe(true);
    expect(shouldShowNotificationToast(prefs, 'TASK_ASSIGNED')).toBe(false);
  });
});
