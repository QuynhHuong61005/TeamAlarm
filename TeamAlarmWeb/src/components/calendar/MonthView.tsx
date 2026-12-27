import { useState } from 'react';
import { CheckSquare, Repeat, Video } from 'lucide-react';
import type { CalendarEvent, TaskItem } from '../../types/api';
import { formatRecurrenceSummaryVN, getEventKey } from '../../lib/recurrence';
import { resolveMeetingLink } from '../../lib/meetingLink';
import { addDays, formatTimeVN, isSameDay, startOfDay } from '../../lib/dateUtils';
import { computeMovedRange, getVisibleRange } from '../../lib/calendarLayout';
import { canEditEvent } from '../../lib/permissions';
import { isTaskOverdue } from '../../lib/taskUtils';
import { useAppStore } from '../../store/useAppStore';

interface MonthViewProps {
  anchorDate: Date;
  events: CalendarEvent[];
  deadlineTasks?: TaskItem[];
  onCreateAt: (start: Date, end: Date) => void;
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onOpenTask?: (taskId: number) => void;
  onMoveEvent: (event: CalendarEvent, nextStart: Date, nextEnd: Date) => Promise<void>;
}

const WEEKDAY_HEADERS = ['T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'CN'];

export function MonthView({
  anchorDate,
  events,
  deadlineTasks = [],
  onCreateAt,
  onOpenEvent,
  onOpenTask,
  onMoveEvent,
}: MonthViewProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const [dragEventKey, setDragEventKey] = useState<string | null>(null);
  const [hoverDayKey, setHoverDayKey] = useState<string | null>(null);

  const { from, to } = getVisibleRange('month', anchorDate);
  const dayCount = Math.round((to.getTime() - from.getTime()) / 86_400_000);
  const days = Array.from({ length: dayCount }, (_, i) => addDays(from, i));
  const weeks = dayCount / 7;
  const today = new Date();

  const handleDropOnDay = async (targetDay: Date) => {
    setHoverDayKey(null);
    if (dragEventKey == null) return;
    const ev = events.find((e) => getEventKey(e) === dragEventKey);
    setDragEventKey(null);
    if (!ev || ev.status !== 'SCHEDULED' || !canEditEvent(ev, user, groups)) return;

    const origDay = startOfDay(new Date(ev.startTime));
    const deltaDays = Math.round((startOfDay(targetDay).getTime() - origDay.getTime()) / 86_400_000);
    if (deltaDays === 0) return;

    const { startTime, endTime } = computeMovedRange(ev.startTime, ev.endTime, deltaDays, 0);
    await onMoveEvent(ev, startTime, endTime);
  };

  return (
    <div className="flex flex-1 flex-col overflow-hidden bg-surface">
      <div className="grid grid-cols-7 border-b border-border text-center text-xs font-semibold text-muted">
        {WEEKDAY_HEADERS.map((h) => (
          <div key={h} className="border-r border-border py-2 last:border-r-0">
            {h}
          </div>
        ))}
      </div>

      <div
        className="grid flex-1 grid-cols-7 overflow-y-auto"
        style={{ gridTemplateRows: `repeat(${weeks}, minmax(105px, 1fr))` }}
      >
        {days.map((day) => {
          const dayKey = day.toISOString();
          const inMonth = day.getMonth() === anchorDate.getMonth();
          const isToday = isSameDay(day, today);
          const dayEvents = events.filter((ev) => isSameDay(new Date(ev.startTime), day));
          const dayTasks = deadlineTasks.filter(
            (t) => t.dueAt && isSameDay(new Date(t.dueAt), day),
          );
          const isDropTarget = hoverDayKey === dayKey;

          return (
            <div
              key={dayKey}
              onClick={() => {
                const start = new Date(day.getFullYear(), day.getMonth(), day.getDate(), 9, 0, 0);
                const end = new Date(day.getFullYear(), day.getMonth(), day.getDate(), 10, 0, 0);
                onCreateAt(start, end);
              }}
              onDragOver={(e) => {
                if (dragEventKey != null) {
                  e.preventDefault();
                  setHoverDayKey(dayKey);
                }
              }}
              onDragLeave={() => {
                if (hoverDayKey === dayKey) setHoverDayKey(null);
              }}
              onDrop={(e) => {
                e.preventDefault();
                handleDropOnDay(day);
              }}
              className={`min-h-[105px] cursor-pointer border-b border-r border-border p-1.5 transition last:border-r-0 ${
                isDropTarget
                  ? 'bg-primary/10'
                  : inMonth
                    ? 'bg-surface hover:bg-bg/70'
                    : 'bg-bg/40 text-muted/70'
              }`}
            >
              <div className="mb-1 flex items-center justify-end">
                <span
                  className={`flex h-6 w-6 items-center justify-center rounded-full text-xs font-medium ${
                    isToday
                      ? 'bg-primary font-semibold text-white'
                      : inMonth
                        ? 'text-fg'
                        : 'text-muted/60'
                  }`}
                >
                  {day.getDate()}
                </span>
              </div>

              <div className="space-y-1">
                {dayEvents.slice(0, 3).map((ev) => {
                  const evKey = getEventKey(ev);
                  const draggable = ev.status === 'SCHEDULED' && canEditEvent(ev, user, groups);
                  const hasMeetingLink = resolveMeetingLink(ev.meetingUrl, ev.location) != null;
                  return (
                    <div
                      key={evKey}
                      draggable={draggable}
                      onDragStart={(e) => {
                        e.stopPropagation();
                        setDragEventKey(evKey);
                      }}
                      onDragEnd={() => {
                        setDragEventKey(null);
                        setHoverDayKey(null);
                      }}
                      onClick={(e) => {
                        e.stopPropagation();
                        onOpenEvent(
                          ev.id,
                          ev.recurrenceInstanceStart || ev.startTime,
                          ev,
                          e.currentTarget.getBoundingClientRect(),
                        );
                      }}
                      title={`${formatTimeVN(ev.startTime)} ${ev.title}${ev.recurring ? ' • ' + formatRecurrenceSummaryVN(ev.recurrenceRule) : ''}`}
                      className={`ta-event-soft flex items-center gap-1 truncate rounded-md px-1.5 py-0.5 text-[11px] font-medium transition ${
                        ev.status === 'CANCELLED' ? 'opacity-45 line-through' : ''
                      } ${draggable ? 'cursor-grab active:cursor-grabbing' : 'cursor-pointer'}`}
                      style={{ '--ev-color': ev.color || '#2563EB' } as React.CSSProperties}
                    >
                      {hasMeetingLink && <Video className="ta-event-accent-text h-2.5 w-2.5 shrink-0" />}
                      {ev.recurring && <Repeat className="h-2.5 w-2.5 shrink-0 opacity-90" />}
                      {ev.linkedTaskId != null && (
                        <CheckSquare className="h-2.5 w-2.5 shrink-0 opacity-90" />
                      )}
                      <span className="hidden opacity-85 sm:inline">{formatTimeVN(ev.startTime)}</span>
                      <span className="truncate">{ev.title}</span>
                    </div>
                  );
                })}
                {dayTasks.slice(0, 2).map((task) => {
                  const overdue = isTaskOverdue(task);
                  const done = task.status === 'DONE';
                  return (
                    <button
                      key={`task-${task.id}`}
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        onOpenTask?.(task.id);
                      }}
                      title={`Hạn công việc: ${task.title}`}
                      className={`flex w-full items-center gap-1 truncate rounded-md border px-1.5 py-0.5 text-left text-[10px] font-semibold transition ${
                        overdue
                          ? 'border-rose-500/40 bg-rose-500/12 text-rose-700 dark:text-rose-300'
                          : done
                            ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-700 line-through opacity-75 dark:text-emerald-300'
                            : 'border-amber-500/35 bg-amber-500/10 text-amber-800 dark:text-amber-300'
                      }`}
                    >
                      <CheckSquare className="h-2.5 w-2.5 shrink-0" />
                      <span className="truncate">{task.title}</span>
                    </button>
                  );
                })}
                {dayEvents.length > 3 && (
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      useAppStore.getState().setAnchorDate(day);
                      useAppStore.getState().setViewMode('day');
                    }}
                    className="w-full rounded px-1 text-left text-[10px] font-semibold text-primary hover:bg-primary/10"
                  >
                    +{dayEvents.length - 3} sự kiện nữa
                  </button>
                )}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
}
