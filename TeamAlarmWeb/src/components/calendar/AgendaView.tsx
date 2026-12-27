import { CheckSquare, Clock, MapPin, Repeat, Users } from 'lucide-react';
import type { CalendarEvent, TaskItem } from '../../types/api';
import { formatRecurrenceSummaryVN, getEventKey } from '../../lib/recurrence';
import {
  formatDateVN,
  formatTimeVN,
  formatWeekdayLongVN,
  isSameDay,
  startOfDay,
} from '../../lib/dateUtils';
import { RSVP_LABELS } from '../../lib/permissions';
import { isTaskOverdue } from '../../lib/taskUtils';

interface AgendaViewProps {
  events: CalendarEvent[];
  deadlineTasks?: TaskItem[];
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onOpenTask?: (taskId: number) => void;
  onCreateEvent: () => void;
}

export function AgendaView({
  events,
  deadlineTasks = [],
  onOpenEvent,
  onOpenTask,
  onCreateEvent,
}: AgendaViewProps) {
  type AgendaEntry =
    | { kind: 'EVENT'; sortMs: number; event: CalendarEvent }
    | { kind: 'TASK'; sortMs: number; task: TaskItem };

  const entries: AgendaEntry[] = [
    ...events.map((event) => ({
      kind: 'EVENT' as const,
      sortMs: new Date(event.startTime).getTime(),
      event,
    })),
    ...deadlineTasks
      .filter((t) => Boolean(t.dueAt))
      .map((task) => ({
        kind: 'TASK' as const,
        sortMs: new Date(task.dueAt!).getTime(),
        task,
      })),
  ].sort((a, b) => a.sortMs - b.sortMs);

  const groups: Array<{ day: Date; items: AgendaEntry[] }> = [];
  for (const entry of entries) {
    const day = startOfDay(new Date(entry.sortMs));
    const last = groups[groups.length - 1];
    if (last && isSameDay(last.day, day)) {
      last.items.push(entry);
    } else {
      groups.push({ day, items: [entry] });
    }
  }

  const today = new Date();

  if (groups.length === 0) {
    return (
      <div className="flex flex-1 flex-col items-center justify-center p-8 text-center">
        <div className="text-base font-semibold text-fg">Không có lịch hẹn nào sắp tới</div>
        <p className="mt-1 text-sm text-muted">
          Tạo lịch hẹn cá nhân hoặc lịch nhóm mới để bắt đầu nhắc nhở.
        </p>
        <button
          type="button"
          onClick={onCreateEvent}
          className="mt-4 rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white transition hover:bg-primary-hover"
        >
          + Tạo lịch mới
        </button>
      </div>
    );
  }

  return (
    <div className="flex-1 overflow-y-auto p-4 sm:p-6">
      <div className="mx-auto max-w-3xl space-y-6">
        {groups.map(({ day, items }) => {
          const isToday = isSameDay(day, today);
          return (
            <section key={day.toISOString()}>
              <div className="mb-2.5 flex items-baseline gap-2.5 border-b border-border pb-1.5">
                <span
                  className={`text-sm font-bold ${isToday ? 'text-primary' : 'text-fg'}`}
                >
                  {isToday ? 'Hôm nay' : formatWeekdayLongVN(day)}
                </span>
                <span className="text-xs text-muted">{formatDateVN(day)}</span>
              </div>

              <div className="space-y-2">
                {items.map((entry) => {
                  if (entry.kind === 'TASK') {
                    const task = entry.task;
                    const overdue = isTaskOverdue(task);
                    const done = task.status === 'DONE';
                    return (
                      <button
                        key={`task-${task.id}`}
                        type="button"
                        onClick={() => onOpenTask?.(task.id)}
                        className={`flex w-full items-center gap-3 rounded-xl border border-dashed px-3.5 py-2.5 text-left transition hover:shadow-xs ${
                          overdue
                            ? 'border-rose-500/45 bg-rose-500/5'
                            : 'border-amber-500/40 bg-amber-500/5'
                        }`}
                      >
                        <CheckSquare
                          className={`h-4 w-4 shrink-0 ${
                            overdue
                              ? 'text-rose-500'
                              : done
                                ? 'text-emerald-500'
                                : 'text-amber-500'
                          }`}
                        />
                        <div className="min-w-0 flex-1">
                          <div className={`truncate text-sm font-semibold ${done ? 'line-through opacity-70' : ''}`}>
                            [Hạn] {task.title}
                          </div>
                          <div className="mt-0.5 flex flex-wrap items-center gap-x-3 text-xs text-muted">
                            {task.dueAt && <span>Hạn lúc {formatTimeVN(task.dueAt)}</span>}
                            {task.groupName && <span>{task.groupName}</span>}
                            {overdue && (
                              <span className="font-bold text-rose-500">QUÁ HẠN</span>
                            )}
                          </div>
                        </div>
                      </button>
                    );
                  }
                  const ev = entry.event;
                  return (
                  <button
                    key={getEventKey(ev)}
                    type="button"
                    onClick={(e) =>
                      onOpenEvent(
                        ev.id,
                        ev.recurrenceInstanceStart || ev.startTime,
                        ev,
                        e.currentTarget.getBoundingClientRect(),
                      )
                    }
                    className={`flex w-full items-stretch gap-3 rounded-xl border border-border bg-surface p-3.5 text-left transition hover:border-primary/40 hover:shadow-xs ${
                      ev.status === 'CANCELLED' ? 'opacity-60' : ''
                    }`}
                  >
                    <span
                      className="w-1 shrink-0 rounded-full"
                      style={{ backgroundColor: ev.color || '#2563EB' }}
                    />
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span
                          className={`inline-flex items-center gap-1.5 truncate text-sm font-semibold ${
                            ev.status === 'CANCELLED' ? 'line-through' : ''
                          }`}
                        >
                          {ev.recurring && (
                            <span
                              className="shrink-0 text-primary"
                              title={formatRecurrenceSummaryVN(ev.recurrenceRule)}
                            >
                              <Repeat className="h-3.5 w-3.5" />
                            </span>
                          )}
                          {ev.linkedTaskId != null && (
                            <CheckSquare className="h-3.5 w-3.5 shrink-0 text-primary" />
                          )}
                          <span className="truncate">{ev.title}</span>
                        </span>
                        {ev.currentUserRsvp && (
                          <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[10px] font-medium text-muted">
                            {RSVP_LABELS[ev.currentUserRsvp] || ev.currentUserRsvp}
                          </span>
                        )}
                      </div>
                      <div className="mt-1.5 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-muted">
                        <span className="inline-flex items-center gap-1">
                          <Clock className="h-3.5 w-3.5" />
                          {formatTimeVN(ev.startTime)} – {formatTimeVN(ev.endTime)}
                        </span>
                        {ev.groupName && (
                          <span className="inline-flex items-center gap-1">
                            <Users className="h-3.5 w-3.5" />
                            {ev.groupName}
                          </span>
                        )}
                        {ev.location && (
                          <span className="inline-flex items-center gap-1 truncate">
                            <MapPin className="h-3.5 w-3.5" />
                            {ev.location}
                          </span>
                        )}
                      </div>
                    </div>
                  </button>
                  );
                })}
              </div>
            </section>
          );
        })}
      </div>
    </div>
  );
}
