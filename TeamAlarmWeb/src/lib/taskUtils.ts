import type {
  ActiveAlarmPayload,
  GroupSummary,
  TaskChecklistItem,
  TaskItem,
  TaskPriority,
  TaskStatus,
  User,
} from '../types/api';

export type TaskQuickFilter = 'ALL' | 'MY' | 'TODAY' | 'OVERDUE' | 'UNASSIGNED';

export const TASK_PRIORITY_LABELS: Record<TaskPriority, string> = {
  LOW: 'Thấp',
  MEDIUM: 'Trung bình',
  HIGH: 'Cao',
  URGENT: 'Khẩn cấp',
};

export const TASK_PRIORITY_CLASSES: Record<TaskPriority, string> = {
  LOW: 'bg-slate-500/12 text-slate-600 dark:text-slate-300 border-slate-500/20',
  MEDIUM: 'bg-blue-500/12 text-blue-700 dark:text-blue-300 border-blue-500/25',
  HIGH: 'bg-amber-500/15 text-amber-700 dark:text-amber-300 border-amber-500/30',
  URGENT: 'bg-rose-500/15 text-rose-700 dark:text-rose-300 border-rose-500/30',
};

export const TASK_PRIORITY_DOT: Record<TaskPriority, string> = {
  LOW: '#64748B',
  MEDIUM: '#2563EB',
  HIGH: '#F59E0B',
  URGENT: '#EF4444',
};

export const TASK_STATUS_LABELS: Record<TaskStatus, string> = {
  TODO: 'Cần làm',
  IN_PROGRESS: 'Đang làm',
  DONE: 'Đã xong',
  CANCELLED: 'Đã hủy',
};

const PRIORITY_ORDER: Record<TaskPriority, number> = {
  URGENT: 0,
  HIGH: 1,
  MEDIUM: 2,
  LOW: 3,
};

export function getAlarmKind(alarm: ActiveAlarmPayload): 'EVENT' | 'TASK' {
  return alarm.kind === 'TASK' ? 'TASK' : 'EVENT';
}

export function getAlarmKey(alarm: ActiveAlarmPayload): string {
  const kind = getAlarmKind(alarm);
  if (alarm.firingId != null) {
    return `${kind}:${Number(alarm.firingId)}`;
  }
  if (kind === 'TASK' && alarm.kind === 'TASK') {
    return `TASK:task-${alarm.taskId}`;
  }
  const evAlarm = alarm as { eventId?: number };
  return `EVENT:ev-${evAlarm.eventId ?? 'unknown'}`;
}

export function isTaskOpen(status: TaskStatus): boolean {
  return status === 'TODO' || status === 'IN_PROGRESS';
}

export function isTaskOverdue(task: Pick<TaskItem, 'status' | 'dueAt'>, nowMs = Date.now()): boolean {
  if (!isTaskOpen(task.status) || !task.dueAt) return false;
  const dueMs = new Date(task.dueAt).getTime();
  return !Number.isNaN(dueMs) && dueMs < nowMs;
}

export function isDueToday(dueAt?: string | null, refDate = new Date()): boolean {
  if (!dueAt) return false;
  const d = new Date(dueAt);
  if (Number.isNaN(d.getTime())) return false;
  return (
    d.getFullYear() === refDate.getFullYear() &&
    d.getMonth() === refDate.getMonth() &&
    d.getDate() === refDate.getDate()
  );
}

export function getLocalTodayBounds(refDate = new Date()): { start: Date; end: Date } {
  const start = new Date(refDate.getFullYear(), refDate.getMonth(), refDate.getDate(), 0, 0, 0, 0);
  const end = new Date(refDate.getFullYear(), refDate.getMonth(), refDate.getDate(), 23, 59, 59, 999);
  return { start, end };
}

export function shouldSuggestCompleteTask(
  taskStatus: TaskStatus,
  items?: TaskChecklistItem[] | null,
): boolean {
  if (!isTaskOpen(taskStatus) || !items || items.length === 0) return false;
  return items.every((it) => it.completed);
}

export function remainingTaskPingSeconds(lastPingedAt?: string | null, nowMs = Date.now()): number {
  if (!lastPingedAt) return 0;
  const ms = new Date(lastPingedAt).getTime();
  if (Number.isNaN(ms)) return 0;
  return Math.max(0, Math.ceil(60 - (nowMs - ms) / 1000));
}

export function getRoleForGroup(
  groups: Map<number, GroupSummary>,
  groupId?: number | null,
): string | null {
  if (groupId == null) return null;
  return groups.get(Number(groupId))?.currentUserRole ?? null;
}

export function canCreateGroupTask(
  groups: Map<number, GroupSummary>,
  groupId?: number | null,
): boolean {
  if (groupId == null) return true;
  const role = getRoleForGroup(groups, groupId);
  return role === 'OWNER' || role === 'ADMIN' || role === 'EDITOR';
}

export function canEditTask(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user) return false;
  if (task.groupId == null) return Number(task.createdBy) === Number(user.id);
  const role = getRoleForGroup(groups, task.groupId);
  if (role === 'OWNER' || role === 'ADMIN') return true;
  if (role === 'EDITOR' && Number(task.createdBy) === Number(user.id)) return true;
  return false;
}

export function canDeleteTask(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  return canEditTask(task, user, groups);
}

export function canUpdateTaskStatus(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
  targetStatus?: TaskStatus,
): boolean {
  if (!user) return false;
  if (task.groupId == null) return Number(task.createdBy) === Number(user.id);
  const role = getRoleForGroup(groups, task.groupId);
  if (role === 'OWNER' || role === 'ADMIN') return true;
  const isAssignee = task.assigneeId != null && Number(task.assigneeId) === Number(user.id);
  const isCreator = Number(task.createdBy) === Number(user.id);
  if (role === 'VIEWER') {
    if (!isAssignee) return false;
    return targetStatus !== 'CANCELLED';
  }
  if (role === 'EDITOR') {
    return isCreator || isAssignee;
  }
  return false;
}

export function canEditChecklist(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user) return false;
  if (task.groupId == null) return Number(task.createdBy) === Number(user.id);
  const role = getRoleForGroup(groups, task.groupId);
  if (role === 'OWNER' || role === 'ADMIN') return true;
  if (role === 'EDITOR') {
    return (
      Number(task.createdBy) === Number(user.id) ||
      (task.assigneeId != null && Number(task.assigneeId) === Number(user.id))
    );
  }
  return false;
}

export function canToggleChecklist(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user) return false;
  if (task.groupId == null) return Number(task.createdBy) === Number(user.id);
  const role = getRoleForGroup(groups, task.groupId);
  if (role === 'OWNER' || role === 'ADMIN') return true;
  const isAssignee = task.assigneeId != null && Number(task.assigneeId) === Number(user.id);
  const isCreator = Number(task.createdBy) === Number(user.id);
  if (role === 'VIEWER') return isAssignee;
  if (role === 'EDITOR') return isCreator || isAssignee;
  return false;
}

export function canClaimTask(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user || task.groupId == null || task.assigneeId != null || !isTaskOpen(task.status)) {
    return false;
  }
  return canCreateGroupTask(groups, task.groupId);
}

export function canTimeblockTask(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user || !isTaskOpen(task.status)) return false;
  return canToggleChecklist(task, user, groups);
}

export function canUnlinkTimeblock(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user || !task.scheduledEventId) return false;
  if (task.hasPrivateTimeblock) return false;
  if (task.scheduledEvent) {
    if (task.scheduledEvent.groupId == null) {
      return Number(task.scheduledEvent.createdBy) === Number(user.id);
    }
    const role = getRoleForGroup(groups, task.scheduledEvent.groupId);
    return (
      role === 'OWNER' ||
      role === 'ADMIN' ||
      (role === 'EDITOR' && Number(task.scheduledEvent.createdBy) === Number(user.id))
    );
  }
  return canEditTask(task, user, groups);
}

export function canPingTask(
  task: TaskItem,
  user: User | null,
  groups: Map<number, GroupSummary>,
): boolean {
  if (!user || task.groupId == null || !isTaskOpen(task.status)) return false;
  const role = getRoleForGroup(groups, task.groupId);
  const isSelfAssignee = task.assigneeId != null && Number(task.assigneeId) === Number(user.id);
  if (isSelfAssignee) return false;
  if (role === 'OWNER' || role === 'ADMIN') return true;
  if (
    role === 'EDITOR' &&
    Number(task.createdBy) === Number(user.id) &&
    task.assigneeId != null
  ) {
    return true;
  }
  return false;
}

export interface TaskClientFilterOptions {
  quickFilter: TaskQuickFilter;
  groupId: string; // '' | 'PERSONAL' | '<id>'
  priority: TaskPriority | '';
  query: string;
  includeCancelled: boolean;
  userId?: number | null;
  now?: Date;
}

export function filterAndSortTasks(tasks: TaskItem[], opts: TaskClientFilterOptions): TaskItem[] {
  const now = opts.now ?? new Date();
  const nowMs = now.getTime();
  const q = opts.query.trim().toLowerCase();

  const filtered = tasks.filter((t) => {
    if (!opts.includeCancelled && t.status === 'CANCELLED') return false;

    if (opts.groupId === 'PERSONAL' && t.groupId != null) return false;
    if (opts.groupId && opts.groupId !== 'PERSONAL' && Number(t.groupId) !== Number(opts.groupId)) {
      return false;
    }

    if (opts.priority && t.priority !== opts.priority) return false;

    if (q) {
      const hay = `${t.title} ${t.description || ''} ${t.assigneeFullName || ''} ${t.groupName || ''}`.toLowerCase();
      if (!hay.includes(q)) return false;
    }

    switch (opts.quickFilter) {
      case 'MY':
        if (opts.userId == null || Number(t.assigneeId) !== Number(opts.userId)) return false;
        break;
      case 'TODAY':
        if (!isTaskOpen(t.status) || !isDueToday(t.dueAt, now)) return false;
        break;
      case 'OVERDUE':
        if (!isTaskOverdue(t, nowMs)) return false;
        break;
      case 'UNASSIGNED':
        if (t.groupId == null || t.assigneeId != null || !isTaskOpen(t.status)) return false;
        break;
      default:
        break;
    }
    return true;
  });

  return filtered.sort((a, b) => {
    const aOpen = isTaskOpen(a.status) ? 0 : 1;
    const bOpen = isTaskOpen(b.status) ? 0 : 1;
    if (aOpen !== bOpen) return aOpen - bOpen;

    const aOver = isTaskOverdue(a, nowMs) ? 0 : 1;
    const bOver = isTaskOverdue(b, nowMs) ? 0 : 1;
    if (aOver !== bOver) return aOver - bOver;

    const aDue = a.dueAt ? new Date(a.dueAt).getTime() : Number.POSITIVE_INFINITY;
    const bDue = b.dueAt ? new Date(b.dueAt).getTime() : Number.POSITIVE_INFINITY;
    if (aDue !== bDue) return aDue - bDue;

    const aPrio = PRIORITY_ORDER[a.priority] ?? 2;
    const bPrio = PRIORITY_ORDER[b.priority] ?? 2;
    if (aPrio !== bPrio) return aPrio - bPrio;

    return b.id - a.id;
  });
}
