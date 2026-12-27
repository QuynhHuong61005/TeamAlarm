import type { CalendarEvent, GroupRoleCode, GroupSummary, User } from '../types/api';

export const ROLE_RANK: Record<GroupRoleCode, number> = {
  OWNER: 4,
  ADMIN: 3,
  EDITOR: 2,
  VIEWER: 1,
};

export const ROLE_LABELS: Record<GroupRoleCode, string> = {
  OWNER: 'Chủ nhóm',
  ADMIN: 'Phó nhóm',
  EDITOR: 'Biên tập viên',
  VIEWER: 'Người xem',
};

export const RSVP_LABELS: Record<string, string> = {
  ACCEPTED: 'Tham gia',
  TENTATIVE: 'Có thể',
  DECLINED: 'Từ chối',
  PENDING: 'Chờ phản hồi',
};

export const EVENT_COLORS = [
  '#2563EB', // Blue
  '#10B981', // Emerald
  '#7C3AED', // Violet
  '#EF4444', // Red
  '#F59E0B', // Amber
  '#06B6D4', // Cyan
  '#EC4899', // Pink
  '#64748B', // Slate
];

export function roleRank(code?: GroupRoleCode | null): number {
  return code ? ROLE_RANK[code] || 0 : 0;
}

export function canCreateInGroup(group?: GroupSummary | null): boolean {
  return Boolean(group && roleRank(group.currentUserRole) >= ROLE_RANK.EDITOR);
}

export function canManageMembers(group?: GroupSummary | null): boolean {
  return Boolean(group && roleRank(group.currentUserRole) >= ROLE_RANK.ADMIN);
}

export function canEditEvent(
  event: CalendarEvent | null | undefined,
  currentUser: User | null | undefined,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!event || !currentUser) return false;
  if (event.groupId == null) {
    return Number(event.createdBy) === Number(currentUser.id);
  }
  const group = groups.get(Number(event.groupId));
  if (!group) return false;
  const rank = roleRank(group.currentUserRole);
  if (rank >= ROLE_RANK.ADMIN) return true;
  return rank === ROLE_RANK.EDITOR && Number(event.createdBy) === Number(currentUser.id);
}

export function canHardDeleteEvent(
  event: CalendarEvent | null | undefined,
  currentUser: User | null | undefined,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!event || !currentUser) return false;
  if (event.groupId == null) {
    return Number(event.createdBy) === Number(currentUser.id);
  }
  const group = groups.get(Number(event.groupId));
  if (!group) return false;
  return group.currentUserRole === 'OWNER' && event.status === 'CANCELLED';
}

export function canChangeMemberRole(
  actorRole: GroupRoleCode,
  targetRole: GroupRoleCode,
  nextRole: GroupRoleCode,
): boolean {
  if (targetRole === 'OWNER' || nextRole === 'OWNER') return false;
  const actorRank = roleRank(actorRole);
  if (actorRank < ROLE_RANK.ADMIN) return false;
  if (actorRole === 'OWNER') return true;
  return roleRank(targetRole) < actorRank && roleRank(nextRole) < actorRank;
}
