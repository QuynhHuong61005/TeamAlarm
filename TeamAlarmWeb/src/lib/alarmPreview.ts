import type { AlarmRecipientItem, ReminderTriggeredPayload, User } from '../types/api';

export function createPreviewAlarmPayload(
  mode: 'SCHEDULED' | 'PING',
  currentUser?: User | null,
): ReminderTriggeredPayload {
  const now = Date.now();
  const startIso = new Date(now + 5 * 60_000).toISOString();
  const endIso = new Date(now + 65 * 60_000).toISOString();

  const selfId = currentUser?.id ?? -101;
  const selfName = currentUser?.fullName || currentUser?.username || 'Bạn (Xem thử)';
  const selfUsername = currentUser?.username || 'demo';

  const teamRoster: AlarmRecipientItem[] = [
    {
      firingId: -1,
      userId: selfId,
      username: selfUsername,
      fullName: selfName,
      avatarUrl: currentUser?.avatarUrl ?? null,
      state: 'PENDING',
      snoozeCount: 0,
      pingCount: 0,
      online: true,
    },
    {
      firingId: -1,
      userId: -102,
      username: 'thuha',
      fullName: 'Lê Thu Hà',
      state: 'ACKED',
      snoozeCount: 0,
      ackedAt: new Date(now - 35_000).toISOString(),
      pingCount: 0,
      online: true,
    },
    {
      firingId: -1,
      userId: -103,
      username: 'quocbao',
      fullName: 'Trần Quốc Bảo',
      state: mode === 'PING' ? 'SNOOZED' : 'PENDING',
      snoozeUntil: mode === 'PING' ? new Date(now + 5 * 60_000).toISOString() : null,
      snoozeCount: mode === 'PING' ? 1 : 0,
      pingCount: 0,
      online: true,
    },
  ];

  return {
    kind: 'EVENT',
    isPreview: true,
    firingId: -1,
    reminderId: -1,
    eventId: -1,
    remindBeforeMinutes: 5,
    channel: 'BOTH',
    eventTitle:
      mode === 'PING'
        ? 'Bảo vệ Đồ án Lập trình Mạng (Demo Ping khẩn 3D)'
        : 'Tổng duyệt bảo vệ TeamAlarm Spatial 3D',
    eventDescription:
      'Bản xem thử báo thức 3D cục bộ — không ảnh hưởng tới dữ liệu nhóm hay lịch thật.',
    eventLocation: 'Phòng Lab B204 / Google Meet',
    eventMeetingUrl: 'https://meet.google.com/ta-demo-2026',
    eventStartTime: startIso,
    eventEndTime: endIso,
    occurrenceStart: startIso,
    occurrenceEnd: endIso,
    groupId: -1,
    groupName: 'Nhóm Đồ Án Lập Trình Mạng',
    eventCreatedBy: selfId,
    triggerReason: mode,
    pingedByFullName: mode === 'PING' ? 'Lê Thu Hà' : null,
    teamRoster,
  };
}
