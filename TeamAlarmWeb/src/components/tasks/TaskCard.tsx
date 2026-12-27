import { useEffect, useState } from 'react';
import {
  CalendarClock,
  Check,
  CheckSquare,
  Clock,
  Hand,
  Link2,
  Loader2,
  Lock,
  Send,
  Timer,
  Users,
} from 'lucide-react';
import type { TaskItem, TaskStatus } from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { useFocusStore } from '../../store/useFocusStore';
import {
  TASK_PRIORITY_CLASSES,
  TASK_PRIORITY_LABELS,
  canClaimTask,
  canPingTask,
  canTimeblockTask,
  canUpdateTaskStatus,
  isTaskOverdue,
  remainingTaskPingSeconds,
} from '../../lib/taskUtils';
import { formatDateTimeVN } from '../../lib/dateUtils';
import { UserAvatar } from '../common/UserAvatar';

interface TaskCardProps {
  task: TaskItem;
  compact?: boolean;
  draggable?: boolean;
  onDragStart?: (task: TaskItem) => void;
  onDragEnd?: () => void;
  onOpen: (task: TaskItem) => void;
  onToggleDone: (task: TaskItem) => Promise<void>;
  onChangeStatus?: (task: TaskItem, nextStatus: TaskStatus) => Promise<void>;
  onClaim: (task: TaskItem) => Promise<void>;
  onTimeblock: (task: TaskItem) => void;
  onPing: (task: TaskItem) => Promise<void>;
}

export function TaskCard({
  task,
  compact = false,
  draggable = false,
  onDragStart,
  onDragEnd,
  onOpen,
  onToggleDone,
  onChangeStatus,
  onClaim,
  onTimeblock,
  onPing,
}: TaskCardProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const [busy, setBusy] = useState<'DONE' | 'CLAIM' | 'PING' | null>(null);
  const [nowTick, setNowTick] = useState(() => Date.now());

  const pingCooldown = remainingTaskPingSeconds(task.lastPingedAt, nowTick);

  useEffect(() => {
    if (pingCooldown <= 0) return;
    const t = window.setInterval(() => setNowTick(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, [pingCooldown]);

  const overdue = isTaskOverdue(task, nowTick);
  const isDone = task.status === 'DONE';
  const isCancelled = task.status === 'CANCELLED';
  const allowStatus = canUpdateTaskStatus(task, user, groups, isDone ? 'TODO' : 'DONE');
  const allowClaim = canClaimTask(task, user, groups);
  const allowTimeblock =
    canTimeblockTask(task, user, groups) &&
    !task.scheduledEventId &&
    !task.hasPrivateTimeblock;
  const allowPing = canPingTask(task, user, groups);

  return (
    <div
      draggable={draggable && canUpdateTaskStatus(task, user, groups)}
      onDragStart={() => onDragStart?.(task)}
      onDragEnd={() => onDragEnd?.()}
      className={`ta-card-elevated group rounded-2xl p-3 transition duration-150 hover:-translate-y-0.5 hover:border-primary/40 ${
        overdue
          ? 'border-rose-500/45 bg-rose-500/[0.03]'
          : ''
      } ${isCancelled ? 'opacity-60' : ''} ${
        draggable && canUpdateTaskStatus(task, user, groups) ? 'cursor-grab active:cursor-grabbing' : ''
      }`}
    >
      <div className="flex items-start gap-2.5">
        <button
          type="button"
          disabled={!allowStatus || busy != null}
          onClick={async (e) => {
            e.stopPropagation();
            setBusy('DONE');
            try {
              await onToggleDone(task);
            } finally {
              setBusy(null);
            }
          }}
          title={isDone ? 'Mở lại công việc' : 'Đánh dấu hoàn thành'}
          className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md border transition ${
            isDone
              ? 'border-emerald-500 bg-emerald-500 text-white'
              : 'border-border bg-bg text-transparent hover:border-primary'
          } disabled:cursor-not-allowed disabled:opacity-50`}
        >
          {busy === 'DONE' ? <Loader2 className="h-3 w-3 animate-spin text-primary" /> : <Check className="h-3.5 w-3.5" />}
        </button>

        <button
          type="button"
          onClick={() => onOpen(task)}
          className="min-w-0 flex-1 text-left"
        >
          <div className="flex flex-wrap items-center gap-1.5">
            <span
              className={`inline-flex items-center rounded-md border px-1.5 py-0.5 text-[10px] font-semibold ${TASK_PRIORITY_CLASSES[task.priority]}`}
            >
              {TASK_PRIORITY_LABELS[task.priority]}
            </span>
            {overdue && (
              <span className="rounded-md bg-rose-500 px-1.5 py-0.5 text-[10px] font-bold text-white">
                QUÁ HẠN
              </span>
            )}
            {isCancelled && (
              <span className="rounded-md bg-slate-500/20 px-1.5 py-0.5 text-[10px] font-semibold text-muted">
                Đã hủy
              </span>
            )}
          </div>

          <div
            className={`mt-1 text-sm font-semibold leading-snug text-fg ${
              isDone || isCancelled ? 'line-through opacity-70' : ''
            }`}
          >
            {task.title}
          </div>

          {!compact && task.description && (
            <p className="mt-1 line-clamp-2 text-xs text-muted">{task.description}</p>
          )}

          <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-[11px] text-muted">
            {task.dueAt && (
              <span
                className={`inline-flex items-center gap-1 font-medium ${
                  overdue ? 'text-rose-600 dark:text-rose-400' : ''
                }`}
              >
                <Clock className="h-3 w-3" />
                {formatDateTimeVN(task.dueAt)}
              </span>
            )}

            {task.groupName ? (
              <span className="inline-flex items-center gap-1">
                <Users className="h-3 w-3" />
                {task.groupName}
              </span>
            ) : (
              <span className="text-emerald-600 dark:text-emerald-400">Cá nhân</span>
            )}

            {task.checklistTotal > 0 && (
              <span className="inline-flex items-center gap-1 font-medium">
                <CheckSquare className="h-3 w-3 text-primary" />
                {task.checklistCompleted}/{task.checklistTotal}
              </span>
            )}

            {task.linkedEvent && (
              <span className="inline-flex items-center gap-1 truncate max-w-[160px]" title={task.linkedEvent.title}>
                <Link2 className="h-3 w-3 text-primary" />
                <span className="truncate">{task.linkedEvent.title}</span>
              </span>
            )}

            {task.hasPrivateTimeblock ? (
              <span className="inline-flex items-center gap-1 rounded bg-surface-2 px-1.5 py-0.5 text-[10px]">
                <Lock className="h-2.5 w-2.5" /> Đã xếp lịch riêng
              </span>
            ) : task.scheduledEvent ? (
              <span className="inline-flex items-center gap-1 rounded bg-primary/10 px-1.5 py-0.5 text-[10px] font-medium text-primary">
                <CalendarClock className="h-2.5 w-2.5" /> Đã xếp lịch
              </span>
            ) : null}
          </div>
        </button>
      </div>

      {/* Footer row: assignee + actions */}
      <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2 border-t border-border/60 pt-2">
        <div className="flex items-center gap-1.5 text-[11px]">
          {task.assigneeId ? (
            <span className="inline-flex items-center gap-1.5 text-fg">
              <UserAvatar
                userId={task.assigneeId}
                avatarUrl={task.assigneeAvatarUrl}
                name={task.assigneeFullName || task.assigneeUsername}
                size="xs"
              />
              <span className="max-w-[120px] truncate">{task.assigneeFullName || task.assigneeUsername}</span>
            </span>
          ) : (
            <span className="rounded bg-amber-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-amber-700 dark:text-amber-300">
              Chưa phân công
            </span>
          )}
        </div>

        <div className="flex items-center gap-1.5">
          {!isDone && !isCancelled && (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                useFocusStore.getState().startFocus({
                  durationMinutes: 25,
                  title: task.title,
                  linkedTaskId: task.id,
                });
              }}
              className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2 py-1 text-[11px] font-medium text-muted transition hover:border-primary/40 hover:text-primary"
              title="Bắt đầu Focus 25 phút cho công việc này"
              aria-label="Bắt đầu tập trung"
            >
              <Timer className="h-3 w-3" />
              {compact ? '' : 'Focus'}
            </button>
          )}
          {allowClaim && (
            <button
              type="button"
              disabled={busy != null}
              onClick={async (e) => {
                e.stopPropagation();
                setBusy('CLAIM');
                try {
                  await onClaim(task);
                } finally {
                  setBusy(null);
                }
              }}
              className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2 py-1 text-[11px] font-semibold text-primary transition hover:bg-primary hover:text-white"
            >
              {busy === 'CLAIM' ? <Loader2 className="h-3 w-3 animate-spin" /> : <Hand className="h-3 w-3" />}
              Nhận việc
            </button>
          )}

          {allowTimeblock && (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onTimeblock(task);
              }}
              className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2 py-1 text-[11px] font-medium text-fg transition hover:border-primary/40 hover:text-primary"
              title="Lên khung giờ làm việc trên Lịch"
            >
              <CalendarClock className="h-3 w-3" />
              {compact ? '' : 'Time-block'}
            </button>
          )}

          {allowPing && (
            <button
              type="button"
              disabled={pingCooldown > 0 || busy != null}
              onClick={async (e) => {
                e.stopPropagation();
                setBusy('PING');
                try {
                  await onPing(task);
                  setNowTick(Date.now());
                } finally {
                  setBusy(null);
                }
              }}
              className="inline-flex items-center gap-1 rounded-lg border border-rose-500/35 bg-rose-500/10 px-2 py-1 text-[11px] font-semibold text-rose-600 transition hover:bg-rose-500 hover:text-white disabled:opacity-55 dark:text-rose-300"
              title="Ping thúc tiến độ (cooldown 60s)"
            >
              {busy === 'PING' ? <Loader2 className="h-3 w-3 animate-spin" /> : <Send className="h-3 w-3" />}
              {pingCooldown > 0 ? `${pingCooldown}s` : 'Ping'}
            </button>
          )}

          {!compact && onChangeStatus && canUpdateTaskStatus(task, user, groups) && !isDone && !isCancelled && (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                void onChangeStatus(task, task.status === 'TODO' ? 'IN_PROGRESS' : 'DONE');
              }}
              className="rounded-lg border border-border px-2 py-1 text-[11px] font-medium text-muted transition hover:bg-surface-2 hover:text-fg"
            >
              {task.status === 'TODO' ? 'Bắt đầu' : 'Xong'}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
