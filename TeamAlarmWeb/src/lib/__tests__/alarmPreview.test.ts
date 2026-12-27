import { describe, expect, it } from 'vitest';
import { createPreviewAlarmPayload } from '../alarmPreview';
import type { User } from '../../types/api';

describe('createPreviewAlarmPayload', () => {
  const sampleUser: User = {
    id: 99,
    username: 'demo_user',
    email: 'demo@teamalarm.local',
    fullName: 'Trần Demo',
    systemRole: 'USER',
    status: 'ACTIVE',
  };

  it('creates a SCHEDULED 3D preview alarm payload with mock meeting link and 3-person roster', () => {
    const payload = createPreviewAlarmPayload('SCHEDULED', sampleUser);
    expect(payload.isPreview).toBe(true);
    expect(payload.firingId).toBe(-1);
    expect(payload.eventId).toBe(-1);
    expect(payload.reminderId).toBe(-1);
    expect(payload.triggerReason).toBe('SCHEDULED');
    expect(payload.eventMeetingUrl).toBe('https://meet.google.com/ta-demo-2026');
    expect(payload.teamRoster).toHaveLength(3);
    expect(payload.teamRoster?.[0].userId).toBe(99);
    expect(payload.teamRoster?.[0].fullName).toBe('Trần Demo');
    expect(new Date(payload.eventEndTime).getTime()).toBeGreaterThan(
      new Date(payload.eventStartTime).getTime(),
    );
  });

  it('switches mood metadata when mode is PING', () => {
    const payload = createPreviewAlarmPayload('PING', null);
    expect(payload.isPreview).toBe(true);
    expect(payload.triggerReason).toBe('PING');
    expect(payload.pingedByFullName).toBeTruthy();
    expect(payload.teamRoster).toHaveLength(3);
  });
});
