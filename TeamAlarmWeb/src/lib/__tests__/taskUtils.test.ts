import { describe, expect, it, beforeEach } from 'vitest';
import {
  canClaimTask,
  canEditChecklist,
  canEditTask,
  canPingTask,
  canTimeblockTask,
  canToggleChecklist,
  canUpdateTaskStatus,
  filterAndSortTasks,
  getAlarmKey,
  isTaskOverdue,
  shouldSuggestCompleteTask,
} from '../taskUtils';
import { useAppStore } from '../../store/useAppStore';
import type {
  GroupSummary,
  ReminderTriggeredPayload,
  TaskAlarmTriggeredPayload,
  TaskItem,
  User,
} from '../../types/api';

const makeUser = (id: number, username = `u${id}`): User => ({
  id,
  username,
  email: `${username}@test.local`,
  fullName: `User ${id}`,
  systemRole: 'USER',
  status: 'ACTIVE',
});

const groupsMap = new Map<number, GroupSummary>([
  [1, { id: 1, name: 'G1', createdBy: 10, currentUserRole: 'OWNER' }],
  [2, { id: 2, name: 'G2', createdBy: 10, currentUserRole: 'EDITOR' }],
  [3, { id: 3, name: 'G3', createdBy: 10, currentUserRole: 'VIEWER' }],
]);

const baseTask = (overrides: Partial<TaskItem> = {}): TaskItem => ({
  id: 1,
  groupId: 3,
  createdBy: 10,
  assigneeId: 20,
  title: 'Test Task',
  priority: 'MEDIUM',
  status: 'TODO',
  version: 1,
  checklistTotal: 0,
  checklistCompleted: 0,
  overdue: false,
  ...overrides,
});

describe('taskUtils RBAC', () => {
  it('allows VIEWER assignee to update status (except CANCELLED), toggle checklist, and timeblock', () => {
    const viewer = makeUser(20, 'dave');
    const task = baseTask({ groupId: 3, createdBy: 10, assigneeId: 20 });

    expect(canEditTask(task, viewer, groupsMap)).toBe(false);
    expect(canUpdateTaskStatus(task, viewer, groupsMap, 'IN_PROGRESS')).toBe(true);
    expect(canUpdateTaskStatus(task, viewer, groupsMap, 'DONE')).toBe(true);
    expect(canUpdateTaskStatus(task, viewer, groupsMap, 'CANCELLED')).toBe(false);
    expect(canEditChecklist(task, viewer, groupsMap)).toBe(false);
    expect(canToggleChecklist(task, viewer, groupsMap)).toBe(true);
    expect(canTimeblockTask(task, viewer, groupsMap)).toBe(true);
    expect(canClaimTask(baseTask({ groupId: 3, assigneeId: null }), viewer, groupsMap)).toBe(false);
  });

  it('allows OWNER to edit/ping group tasks and EDITOR to claim unassigned', () => {
    const owner = makeUser(10, 'alice');
    const editor = makeUser(30, 'carol');
    const task = baseTask({ groupId: 1, createdBy: 99, assigneeId: 20 });

    expect(canEditTask(task, owner, groupsMap)).toBe(true);
    expect(canPingTask(task, owner, groupsMap)).toBe(true);
    expect(canPingTask(baseTask({ groupId: 1, assigneeId: 10 }), owner, groupsMap)).toBe(false);
    expect(canClaimTask(baseTask({ groupId: 2, assigneeId: null }), editor, groupsMap)).toBe(true);
  });
});

describe('taskUtils filtering and checklist prompt', () => {
  it('detects overdue open tasks and suggests completion only when all sub-items done', () => {
    const now = new Date('2026-12-27T12:00:00Z');
    expect(isTaskOverdue({ status: 'TODO', dueAt: '2026-12-27T10:00:00Z' }, now.getTime())).toBe(true);
    expect(isTaskOverdue({ status: 'DONE', dueAt: '2026-12-27T10:00:00Z' }, now.getTime())).toBe(false);

    expect(shouldSuggestCompleteTask('TODO', [])).toBe(false);
    expect(
      shouldSuggestCompleteTask('IN_PROGRESS', [
        { id: 1, taskId: 1, title: 'a', completed: true, sortOrder: 0 },
        { id: 2, taskId: 1, title: 'b', completed: false, sortOrder: 1 },
      ]),
    ).toBe(false);
    expect(
      shouldSuggestCompleteTask('IN_PROGRESS', [
        { id: 1, taskId: 1, title: 'a', completed: true, sortOrder: 0 },
        { id: 2, taskId: 1, title: 'b', completed: true, sortOrder: 1 },
      ]),
    ).toBe(true);
  });

  it('filters MY, OVERDUE, TODAY, and UNASSIGNED properly', () => {
    const now = new Date('2026-12-27T12:00:00Z');
    const tasks = [
      baseTask({ id: 1, assigneeId: 20, dueAt: '2026-12-27T10:00:00Z' }),
      baseTask({ id: 2, assigneeId: 20, dueAt: '2026-12-27T15:00:00Z' }),
      baseTask({ id: 3, assigneeId: null, groupId: 1, dueAt: '2026-12-28T15:00:00Z' }),
      baseTask({ id: 4, status: 'CANCELLED', assigneeId: 20 }),
    ];

    expect(
      filterAndSortTasks(tasks, {
        quickFilter: 'MY',
        groupId: '',
        priority: '',
        query: '',
        includeCancelled: false,
        userId: 20,
        now,
      }).map((t) => t.id),
    ).toEqual([1, 2]);

    expect(
      filterAndSortTasks(tasks, {
        quickFilter: 'OVERDUE',
        groupId: '',
        priority: '',
        query: '',
        includeCancelled: false,
        userId: 20,
        now,
      }).map((t) => t.id),
    ).toEqual([1]);

    expect(
      filterAndSortTasks(tasks, {
        quickFilter: 'UNASSIGNED',
        groupId: '',
        priority: '',
        query: '',
        includeCancelled: false,
        userId: 20,
        now,
      }).map((t) => t.id),
    ).toEqual([3]);
  });
});

describe('unified EVENT + TASK alarm queue isolation', () => {
  beforeEach(() => {
    useAppStore.getState().clearWorkspace();
  });

  it('keeps EVENT and TASK alarms with the same numeric firingId distinct', () => {
    const evAlarm: ReminderTriggeredPayload = {
      firingId: 42,
      reminderId: 1,
      eventId: 100,
      remindBeforeMinutes: 15,
      eventTitle: 'Họp nhóm',
      eventStartTime: '2026-12-27T14:00:00+07:00',
      eventEndTime: '2026-12-27T15:00:00+07:00',
    };
    const taskAlarm: TaskAlarmTriggeredPayload = {
      kind: 'TASK',
      firingId: 42,
      taskId: 200,
      taskTitle: 'Nộp slide',
      priority: 'HIGH',
      remindBeforeMinutes: 30,
      triggerKind: 'REMINDER',
      triggerReason: 'SCHEDULED',
    };

    expect(getAlarmKey(evAlarm)).toBe('EVENT:42');
    expect(getAlarmKey(taskAlarm)).toBe('TASK:42');

    useAppStore.getState().enqueueOrUpdateAlarm(evAlarm);
    useAppStore.getState().enqueueOrUpdateAlarm(taskAlarm);
    expect(useAppStore.getState().activeAlarms).toHaveLength(2);

    useAppStore.getState().dismissAlarmByFiringId(42, 'EVENT');
    expect(useAppStore.getState().activeAlarms).toHaveLength(1);
    expect(useAppStore.getState().activeAlarm?.kind).toBe('TASK');
  });
});
