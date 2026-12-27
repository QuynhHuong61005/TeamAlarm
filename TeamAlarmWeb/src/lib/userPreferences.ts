import type { AlarmSoundPreset, NotificationType, UserPreferences } from '../types/api';

export const DEFAULT_USER_PREFERENCES: UserPreferences = {
  alarmSound: 'CHIME',
  alarmVolume: 80,
  alarmRepeat: true,
  dndEnabled: false,
  dndStartTime: '22:00',
  dndEndTime: '07:00',
  dndTimezone: 'Asia/Ho_Chi_Minh',
  dndAllowUrgentPing: true,
  notifyGroupInvite: true,
  notifyPoll: true,
  notifyTask: true,
  notifyEventAlarm: true,
};

export const ALARM_SOUND_OPTIONS: Array<{ value: AlarmSoundPreset; label: string; description: string }> = [
  { value: 'CHIME', label: 'Chuông hiện đại', description: 'Giai điệu trong trẻo, mặc định' },
  { value: 'GENTLE', label: 'Nhẹ nhàng', description: 'Âm thanh êm dịu, không gây giật mình' },
  { value: 'CLASSIC', label: 'Báo thức cổ điển', description: 'Nhịp chuông bíp kép quen thuộc' },
  { value: 'URGENT', label: 'Khẩn cấp', description: 'Nhịp nhanh, rõ ràng, dễ chú ý' },
  { value: 'DIGITAL', label: 'Điện tử', description: 'Âm sắc đồng hồ số gọn gàng' },
];

function parseMinutes(hhmm: string): number | null {
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm.trim());
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  if (h < 0 || h > 23 || min < 0 || min > 59) return null;
  return h * 60 + min;
}

function getCurrentMinutesInZone(now: Date, timeZone: string): number {
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
      timeZone,
    }).formatToParts(now);
    const h = Number(parts.find((p) => p.type === 'hour')?.value ?? '0');
    const min = Number(parts.find((p) => p.type === 'minute')?.value ?? '0');
    return (h % 24) * 60 + min;
  } catch {
    return now.getHours() * 60 + now.getMinutes();
  }
}

export function isInQuietHours(prefs: UserPreferences | null | undefined, now: Date = new Date()): boolean {
  if (!prefs || !prefs.dndEnabled) return false;
  const start = parseMinutes(prefs.dndStartTime);
  const end = parseMinutes(prefs.dndEndTime);
  if (start == null || end == null || start === end) return false;
  const cur = getCurrentMinutesInZone(now, prefs.dndTimezone || 'Asia/Ho_Chi_Minh');
  if (start < end) {
    return cur >= start && cur < end;
  }
  // Khung giờ qua đêm (ví dụ 22:00 -> 07:00)
  return cur >= start || cur < end;
}

export function shouldPlayAlarmSound(
  prefs: UserPreferences | null | undefined,
  isUrgentPing: boolean,
  now: Date = new Date(),
): boolean {
  if (!prefs) return true;
  if (!prefs.notifyEventAlarm && !isUrgentPing) return false;
  if (isInQuietHours(prefs, now)) {
    return Boolean(isUrgentPing && prefs.dndAllowUrgentPing);
  }
  return prefs.alarmVolume > 0;
}

export function shouldShowNotificationToast(
  prefs: UserPreferences | null | undefined,
  type: NotificationType,
  now: Date = new Date(),
): boolean {
  if (!prefs) return true;
  const isUrgent = type === 'ALARM_PING' || type === 'TASK_PING';
  if (isInQuietHours(prefs, now) && !(isUrgent && prefs.dndAllowUrgentPing)) {
    return false;
  }
  if (type === 'GROUP_INVITE' || type === 'ROLE_CHANGED') return prefs.notifyGroupInvite;
  if (type === 'POLL_CREATED' || type === 'POLL_CLOSED' || type === 'POLL_FINALIZED') return prefs.notifyPoll;
  if (type.startsWith('TASK_')) return prefs.notifyTask;
  if (type === 'REMINDER' || type === 'ALARM_PING') return prefs.notifyEventAlarm;
  return true;
}
