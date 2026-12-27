import { describe, expect, it } from 'vitest';
import {
  canChangeMemberRole,
  canCreateInGroup,
  canEditEvent,
  canHardDeleteEvent,
  canManageMembers,
} from '../permissions';
import type { CalendarEvent, GroupSummary, User } from '../../types/api';

const alice: User = {
  id: 1,
  username: 'alice',
  email: 'alice@local',
  fullName: 'Alice',
  systemRole: 'USER',
  status: 'ACTIVE',
};

const makeGroup = (id: number, role: GroupSummary['currentUserRole']): GroupSummary => ({
  id,
  name: `Group ${id}`,
  createdBy: 1,
  currentUserRole: role,
});

const makeEvent = (overrides: Partial<CalendarEvent>): CalendarEvent => ({
  id: 100,
  createdBy: 1,
  title: 'Event',
  color: '#2563EB',
  startTime: '2026-12-26T09:00:00+07:00',
  endTime: '2026-12-26T10:00:00+07:00',
  status: 'SCHEDULED',
  version: 1,
  ...overrides,
});

describe('permissions', () => {
  it('allows creating group events only for EDITOR and above', () => {
    expect(canCreateInGroup(makeGroup(1, 'OWNER'))).toBe(true);
    expect(canCreateInGroup(makeGroup(1, 'ADMIN'))).toBe(true);
    expect(canCreateInGroup(makeGroup(1, 'EDITOR'))).toBe(true);
    expect(canCreateInGroup(makeGroup(1, 'VIEWER'))).toBe(false);
    expect(canCreateInGroup(undefined)).toBe(false);
  });

  it('enforces edit rules for personal and group events across all 4 roles', () => {
    const groups = new Map<number, GroupSummary>([
      [1, makeGroup(1, 'OWNER')],
      [2, makeGroup(2, 'ADMIN')],
      [3, makeGroup(3, 'EDITOR')],
      [4, makeGroup(4, 'VIEWER')],
    ]);

    expect(canEditEvent(makeEvent({ groupId: null, createdBy: 1 }), alice, groups)).toBe(true);
    expect(canEditEvent(makeEvent({ groupId: null, createdBy: 2 }), alice, groups)).toBe(false);

    expect(canEditEvent(makeEvent({ groupId: 1, createdBy: 99 }), alice, groups)).toBe(true);
    expect(canEditEvent(makeEvent({ groupId: 2, createdBy: 99 }), alice, groups)).toBe(true);
    expect(canEditEvent(makeEvent({ groupId: 3, createdBy: 1 }), alice, groups)).toBe(true);
    expect(canEditEvent(makeEvent({ groupId: 3, createdBy: 99 }), alice, groups)).toBe(false);
    expect(canEditEvent(makeEvent({ groupId: 4, createdBy: 1 }), alice, groups)).toBe(false);
  });

  it('allows hard delete for own personal event or OWNER on CANCELLED group event only', () => {
    const groups = new Map<number, GroupSummary>([
      [1, makeGroup(1, 'OWNER')],
      [2, makeGroup(2, 'ADMIN')],
    ]);

    expect(canHardDeleteEvent(makeEvent({ groupId: null, createdBy: 1, status: 'SCHEDULED' }), alice, groups)).toBe(true);
    expect(canHardDeleteEvent(makeEvent({ groupId: 1, createdBy: 1, status: 'SCHEDULED' }), alice, groups)).toBe(false);
    expect(canHardDeleteEvent(makeEvent({ groupId: 1, createdBy: 1, status: 'CANCELLED' }), alice, groups)).toBe(true);
    expect(canHardDeleteEvent(makeEvent({ groupId: 2, createdBy: 1, status: 'CANCELLED' }), alice, groups)).toBe(false);
  });

  it('enforces member management hierarchy', () => {
    expect(canManageMembers(makeGroup(1, 'OWNER'))).toBe(true);
    expect(canManageMembers(makeGroup(1, 'ADMIN'))).toBe(true);
    expect(canManageMembers(makeGroup(1, 'EDITOR'))).toBe(false);
    expect(canManageMembers(makeGroup(1, 'VIEWER'))).toBe(false);

    expect(canChangeMemberRole('OWNER', 'ADMIN', 'EDITOR')).toBe(true);
    expect(canChangeMemberRole('OWNER', 'OWNER', 'ADMIN')).toBe(false);
    expect(canChangeMemberRole('ADMIN', 'ADMIN', 'EDITOR')).toBe(false);
    expect(canChangeMemberRole('ADMIN', 'EDITOR', 'ADMIN')).toBe(false);
    expect(canChangeMemberRole('ADMIN', 'EDITOR', 'VIEWER')).toBe(true);
  });
});
