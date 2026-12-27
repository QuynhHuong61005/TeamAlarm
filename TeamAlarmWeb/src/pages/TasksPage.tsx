import { useCallback, useEffect, useMemo, useState } from 'react';
import { Columns3, List, Plus, Search } from 'lucide-react';
import type { TaskItem, TaskPriority, TaskStatus } from '../types/api';
import { useAppStore } from '../store/useAppStore';
import { wsClient } from '../lib/wsClient';
import {
  TASK_PRIORITY_LABELS,
  TASK_STATUS_LABELS,
  type TaskQuickFilter,
  canUpdateTaskStatus,
  filterAndSortTasks,
  getLocalTodayBounds,
} from '../lib/taskUtils';
import { toIsoWithLocalOffset } from '../lib/dateUtils';
import { PageTransition } from '../components/motion/MotionPrimitives';
import { TaskCard } from '../components/tasks/TaskCard';
import { TimeblockTaskModal } from '../components/tasks/TimeblockTaskModal';

interface TasksPageProps {
  onCreateTask: (groupId?: number | null) => void;
  onOpenTask: (task: TaskItem) => void;
}

const KANBAN_COLUMNS: Array<{ status: TaskStatus; label: string; accent: string }> = [
  { status: 'TODO', label: 'Cần làm', accent: 'border-t-slate-400' },
  { status: 'IN_PROGRESS', label: 'Đang làm', accent: 'border-t-blue-500' },
  { status: 'DONE', label: 'Đã xong', accent: 'border-t-emerald-500' },
];

export function TasksPage({ onCreateTask, onOpenTask }: TasksPageProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const tasksMap = useAppStore((s) => s.tasks);
  const wsStatus = useAppStore((s) => s.wsStatus);
  const replaceTasks = useAppStore((s) => s.replaceTasks);
  const upsertTask = useAppStore((s) => s.upsertTask);
  const setTaskBadgeCount = useAppStore((s) => s.setTaskBadgeCount);
  const pushToast = useAppStore((s) => s.pushToast);

  const [displayMode, setDisplayMode] = useState<'kanban' | 'list'>('kanban');
  const [quickFilter, setQuickFilter] = useState<TaskQuickFilter>('ALL');
  const [groupFilter, setGroupFilter] = useState<string>('');
  const [priorityFilter, setPriorityFilter] = useState<TaskPriority | ''>('');
  const [query, setQuery] = useState('');
  const [includeCancelled, setIncludeCancelled] = useState(false);

  const [dragTask, setDragTask] = useState<TaskItem | null>(null);
  const [hoverCol, setHoverCol] = useState<TaskStatus | null>(null);
  const [timeblockTask, setTimeblockTask] = useState<TaskItem | null>(null);

  const loadTasks = useCallback(async () => {
    try {
      const { end } = getLocalTodayBounds();
      const resp = await wsClient.request<{ tasks: TaskItem[]; badgeCount?: number }>('TASK_LIST', {
        scope: 'ALL',
        todayEnd: toIsoWithLocalOffset(end),
      });
      replaceTasks(resp.data.tasks || []);
      if (typeof resp.data.badgeCount === 'number') {
        setTaskBadgeCount(resp.data.badgeCount);
      }
    } catch {
      // handled silently if reconnecting
    }
  }, [replaceTasks, setTaskBadgeCount]);

  useEffect(() => {
    if (wsStatus === 'CONNECTED') {
      void loadTasks();
    }
  }, [loadTasks, wsStatus]);

  const allTasks = useMemo(() => Array.from(tasksMap.values()), [tasksMap]);
  const filteredTasks = useMemo(
    () =>
      filterAndSortTasks(allTasks, {
        quickFilter,
        groupId: groupFilter,
        priority: priorityFilter,
        query,
        includeCancelled,
        userId: user?.id ?? null,
      }),
    [allTasks, quickFilter, groupFilter, priorityFilter, query, includeCancelled, user?.id],
  );

  const handleStatusChange = async (task: TaskItem, nextStatus: TaskStatus) => {
    if (task.status === nextStatus) return;
    if (!canUpdateTaskStatus(task, user, groups, nextStatus)) {
      pushToast('Bạn không có quyền đổi trạng thái công việc này.', 'warning');
      return;
    }
    const prev = task;
    upsertTask({ ...task, status: nextStatus });
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: task.id,
        expectedVersion: task.version,
        status: nextStatus,
      });
      upsertTask(resp.data.task);
      await loadTasks();
    } catch (err) {
      upsertTask(prev);
      pushToast(err instanceof Error ? err.message : 'Không thể đổi trạng thái công việc', 'error');
    }
  };

  const handleToggleDone = async (task: TaskItem) => {
    await handleStatusChange(task, task.status === 'DONE' ? 'TODO' : 'DONE');
  };

  const handleClaim = async (task: TaskItem) => {
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_CLAIM', {
        taskId: task.id,
        expectedVersion: task.version,
      });
      upsertTask(resp.data.task);
      pushToast('Đã nhận phụ trách công việc!', 'success');
      await loadTasks();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể nhận việc', 'error');
    }
  };

  const handlePing = async (task: TaskItem) => {
    try {
      await wsClient.request('TASK_PING', { taskId: task.id });
      pushToast(`Đã gửi Ping thúc cho "${task.title}"`, 'success');
      await loadTasks();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể Ping thúc', 'warning');
    }
  };

  const groupList = Array.from(groups.values());

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden bg-bg">
      {/* Header & Controls */}
      <PageTransition className="shrink-0 space-y-3 border-b border-border bg-surface/90 px-4 py-3.5 backdrop-blur-sm sm:px-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="text-lg font-bold tracking-tight text-fg">Công việc &amp; Checklist</h1>
            <p className="text-xs text-muted">
              Quản lý đầu việc cá nhân, nhóm, Action Items sau họp và nhắc hạn tự động.
            </p>
          </div>
          <button
            type="button"
            onClick={() =>
              onCreateTask(groupFilter && groupFilter !== 'PERSONAL' ? Number(groupFilter) : null)
            }
            className="ta-btn-primary inline-flex items-center gap-1.5 rounded-xl px-4 py-2 text-sm font-semibold"
          >
            <Plus className="h-4 w-4" /> Tạo công việc
          </button>
        </div>

        {/* Filter bar */}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-1.5">
            {(
              [
                ['ALL', 'Tất cả'],
                ['MY', 'Của tôi'],
                ['TODAY', 'Hôm nay'],
                ['OVERDUE', 'Quá hạn'],
                ['UNASSIGNED', 'Chưa phân công'],
              ] as Array<[TaskQuickFilter, string]>
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                onClick={() => setQuickFilter(key)}
                className={`rounded-lg px-2.5 py-1.5 text-xs font-semibold transition ${
                  quickFilter === key
                    ? key === 'OVERDUE'
                      ? 'bg-rose-500 text-white'
                      : 'bg-primary text-white'
                    : 'bg-bg text-muted hover:bg-surface-2 hover:text-fg'
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted" />
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Tìm công việc..."
                className="w-40 rounded-lg border border-border bg-bg py-1.5 pl-8 pr-2.5 text-xs outline-none focus:border-primary sm:w-48"
              />
            </div>

            <select
              value={groupFilter}
              onChange={(e) => setGroupFilter(e.target.value)}
              className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary"
            >
              <option value="">Mọi phạm vi</option>
              <option value="PERSONAL">Cá nhân</option>
              {groupList.map((g) => (
                <option key={g.id} value={g.id}>
                  {g.name}
                </option>
              ))}
            </select>

            <select
              value={priorityFilter}
              onChange={(e) => setPriorityFilter(e.target.value as TaskPriority | '')}
              className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary"
            >
              <option value="">Mọi ưu tiên</option>
              {(['URGENT', 'HIGH', 'MEDIUM', 'LOW'] as TaskPriority[]).map((p) => (
                <option key={p} value={p}>
                  {TASK_PRIORITY_LABELS[p]}
                </option>
              ))}
            </select>

            <label className="inline-flex cursor-pointer items-center gap-1.5 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-muted">
              <input
                type="checkbox"
                checked={includeCancelled}
                onChange={(e) => setIncludeCancelled(e.target.checked)}
                className="h-3.5 w-3.5 rounded accent-primary"
              />
              Đã hủy
            </label>

            <div className="inline-flex overflow-hidden rounded-lg border border-border bg-bg p-0.5">
              <button
                type="button"
                onClick={() => setDisplayMode('kanban')}
                className={`inline-flex items-center gap-1 rounded-md px-2.5 py-1 text-xs font-semibold transition ${
                  displayMode === 'kanban' ? 'bg-surface text-primary shadow-xs' : 'text-muted'
                }`}
              >
                <Columns3 className="h-3.5 w-3.5" /> Kanban
              </button>
              <button
                type="button"
                onClick={() => setDisplayMode('list')}
                className={`inline-flex items-center gap-1 rounded-md px-2.5 py-1 text-xs font-semibold transition ${
                  displayMode === 'list' ? 'bg-surface text-primary shadow-xs' : 'text-muted'
                }`}
              >
                <List className="h-3.5 w-3.5" /> Danh sách
              </button>
            </div>
          </div>
        </div>
      </PageTransition>

      {/* Main Content */}
      <div className="flex-1 overflow-y-auto p-4 sm:p-6">
        {filteredTasks.length === 0 ? (
          <div className="mx-auto flex max-w-md flex-col items-center justify-center rounded-2xl border border-dashed border-border bg-surface/60 px-6 py-14 text-center">
            <div className="text-sm font-semibold text-fg">Không có công việc phù hợp</div>
            <p className="mt-1 text-xs text-muted">
              Thử đổi bộ lọc hoặc bấm nút tạo công việc mới để bắt đầu theo dõi deadline.
            </p>
            <button
              type="button"
              onClick={() => onCreateTask()}
              className="mt-4 rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white hover:bg-primary-hover"
            >
              + Tạo công việc
            </button>
          </div>
        ) : displayMode === 'list' ? (
          <div className="mx-auto max-w-4xl space-y-2.5">
            {filteredTasks.map((task) => (
              <TaskCard
                key={task.id}
                task={task}
                onOpen={onOpenTask}
                onToggleDone={handleToggleDone}
                onChangeStatus={handleStatusChange}
                onClaim={handleClaim}
                onTimeblock={(t) => setTimeblockTask(t)}
                onPing={handlePing}
              />
            ))}
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
            {KANBAN_COLUMNS.map((col) => {
              const items = filteredTasks.filter((t) => t.status === col.status);
              const isHover = hoverCol === col.status;
              return (
                <section
                  key={col.status}
                  onDragOver={(e) => {
                    if (dragTask) {
                      e.preventDefault();
                      setHoverCol(col.status);
                    }
                  }}
                  onDragLeave={() => {
                    if (hoverCol === col.status) setHoverCol(null);
                  }}
                  onDrop={(e) => {
                    e.preventDefault();
                    setHoverCol(null);
                    if (dragTask) {
                      void handleStatusChange(dragTask, col.status);
                      setDragTask(null);
                    }
                  }}
                  className={`flex min-h-[280px] flex-col rounded-2xl border border-t-4 border-border bg-surface/50 p-3 transition ${col.accent} ${
                    isHover ? 'ring-2 ring-primary/40 bg-primary/5' : ''
                  }`}
                >
                  <div className="mb-3 flex items-center justify-between px-1">
                    <h2 className="text-sm font-bold text-fg">{TASK_STATUS_LABELS[col.status]}</h2>
                    <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[11px] font-semibold text-muted">
                      {items.length}
                    </span>
                  </div>
                  <div className="space-y-2.5">
                    {items.map((task) => (
                      <TaskCard
                        key={task.id}
                        task={task}
                        compact
                        draggable
                        onDragStart={setDragTask}
                        onDragEnd={() => {
                          setDragTask(null);
                          setHoverCol(null);
                        }}
                        onOpen={onOpenTask}
                        onToggleDone={handleToggleDone}
                        onClaim={handleClaim}
                        onTimeblock={(t) => setTimeblockTask(t)}
                        onPing={handlePing}
                      />
                    ))}
                  </div>
                </section>
              );
            })}
          </div>
        )}

        {includeCancelled && displayMode === 'kanban' && (
          (() => {
            const cancelled = filteredTasks.filter((t) => t.status === 'CANCELLED');
            if (cancelled.length === 0) return null;
            return (
              <section className="mt-5 rounded-2xl border border-border bg-surface/40 p-3">
                <h2 className="mb-2 text-xs font-bold uppercase tracking-wider text-muted">
                  Đã hủy ({cancelled.length})
                </h2>
                <div className="grid grid-cols-1 gap-2.5 md:grid-cols-2 lg:grid-cols-3">
                  {cancelled.map((task) => (
                    <TaskCard
                      key={task.id}
                      task={task}
                      compact
                      onOpen={onOpenTask}
                      onToggleDone={handleToggleDone}
                      onClaim={handleClaim}
                      onTimeblock={(t) => setTimeblockTask(t)}
                      onPing={handlePing}
                    />
                  ))}
                </div>
              </section>
            );
          })()
        )}
      </div>

      <TimeblockTaskModal
        open={timeblockTask != null}
        task={timeblockTask}
        onClose={() => setTimeblockTask(null)}
        onCreated={async (updatedTask) => {
          upsertTask(updatedTask);
          await loadTasks();
        }}
      />
    </div>
  );
}
