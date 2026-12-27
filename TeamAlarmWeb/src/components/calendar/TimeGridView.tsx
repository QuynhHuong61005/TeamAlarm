import { type PointerEvent as ReactPointerEvent, useEffect, useRef, useState } from 'react';
import { CheckSquare, Repeat, Video } from 'lucide-react';
import type { CalendarEvent, TaskItem } from '../../types/api';
import { isTaskOverdue } from '../../lib/taskUtils';
import { formatRecurrenceSummaryVN, getEventKey } from '../../lib/recurrence';
import { resolveMeetingLink } from '../../lib/meetingLink';
import { computeDragCreateRange } from '../../lib/dragCreate';
import {
  addDays,
  formatTimeVN,
  formatWeekdayShortVN,
  isSameDay,
  pad2,
  startOfDay,
  startOfWeekMonday,
} from '../../lib/dateUtils';
import {
  computeMovedRange,
  computeResizedEnd,
  layoutOverlappingEvents,
  snapMinutesTo15,
} from '../../lib/calendarLayout';
import { canEditEvent } from '../../lib/permissions';
import { useAppStore } from '../../store/useAppStore';

const HOUR_HEIGHT = 48; // px per hour
const HOURS = Array.from({ length: 24 }, (_, i) => i);

interface TimeGridViewProps {
  mode: 'day' | 'week';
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
  onUpdateEventTime: (event: CalendarEvent, nextStart: Date, nextEnd: Date) => Promise<void>;
}

interface DragState {
  kind: 'move' | 'resize';
  event: CalendarEvent;
  originDayIndex: number;
  startX: number;
  startY: number;
  colWidth: number;
  moved: boolean;
  deltaDays: number;
  deltaMinutes: number;
  nextEndMinutes: number;
  anchorRect?: DOMRect;
}

interface CreateDragState {
  dayIndex: number;
  day: Date;
  anchorY: number;
  anchorMinutes: number;
  currentMinutes: number;
  moved: boolean;
}

export function TimeGridView({
  mode,
  anchorDate,
  events,
  deadlineTasks = [],
  onCreateAt,
  onOpenEvent,
  onOpenTask,
  onUpdateEventTime,
}: TimeGridViewProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);

  const scrollRef = useRef<HTMLDivElement>(null);
  const colsContainerRef = useRef<HTMLDivElement>(null);
  const [now, setNow] = useState(() => new Date());
  const [drag, setDrag] = useState<DragState | null>(null);
  const [createDrag, setCreateDrag] = useState<CreateDragState | null>(null);

  const days =
    mode === 'day'
      ? [startOfDay(anchorDate)]
      : Array.from({ length: 7 }, (_, i) => addDays(startOfWeekMonday(anchorDate), i));

  // Auto-scroll to 07:00 or current hour - 1 on mount / mode change
  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    const currentHour = new Date().getHours();
    const targetHour = currentHour >= 7 && currentHour <= 21 ? currentHour - 1 : 7;
    el.scrollTop = Math.max(0, targetHour * HOUR_HEIGHT);
  }, [mode]);

  // Update red current-time line every 60s
  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 60_000);
    return () => window.clearInterval(timer);
  }, []);

  // Pointer listeners during active drag/resize
  useEffect(() => {
    if (!drag) return;

    const onMove = (e: PointerEvent) => {
      const dx = e.clientX - drag.startX;
      const dy = e.clientY - drag.startY;
      const moved = drag.moved || Math.hypot(dx, dy) > 5;
      if (!moved) return;

      const rawDeltaMin = (dy / HOUR_HEIGHT) * 60;
      const snappedDeltaMin = snapMinutesTo15(rawDeltaMin);

      if (drag.kind === 'move') {
        const rawDeltaDays = mode === 'week' && drag.colWidth > 0 ? Math.round(dx / drag.colWidth) : 0;
        const clampedDeltaDays = Math.max(
          -drag.originDayIndex,
          Math.min(days.length - 1 - drag.originDayIndex, rawDeltaDays),
        );
        setDrag((prev) =>
          prev
            ? { ...prev, moved: true, deltaDays: clampedDeltaDays, deltaMinutes: snappedDeltaMin }
            : null,
        );
      } else {
        const origStart = new Date(drag.event.startTime);
        const origEnd = new Date(drag.event.endTime);
        const origEndMin = origEnd.getHours() * 60 + origEnd.getMinutes();
        const origStartMin = origStart.getHours() * 60 + origStart.getMinutes();
        const nextEndMin = Math.max(
          origStartMin + 15,
          Math.min(1440, snapMinutesTo15(origEndMin + rawDeltaMin)),
        );
        setDrag((prev) => (prev ? { ...prev, moved: true, nextEndMinutes: nextEndMin } : null));
      }
    };

    const onUp = () => {
      const finished = drag;
      setDrag(null);
      if (!finished.moved) {
        onOpenEvent(
          finished.event.id,
          finished.event.recurrenceInstanceStart || finished.event.startTime,
          finished.event,
          finished.anchorRect,
        );
        return;
      }
      if (finished.kind === 'move') {
        if (finished.deltaDays === 0 && finished.deltaMinutes === 0) return;
        const { startTime, endTime } = computeMovedRange(
          finished.event.startTime,
          finished.event.endTime,
          finished.deltaDays,
          finished.deltaMinutes,
        );
        onUpdateEventTime(finished.event, startTime, endTime);
      } else {
        const nextEnd = computeResizedEnd(finished.event.startTime, finished.nextEndMinutes);
        if (nextEnd.getTime() === new Date(finished.event.endTime).getTime()) return;
        onUpdateEventTime(finished.event, new Date(finished.event.startTime), nextEnd);
      }
    };

    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    window.addEventListener('pointercancel', onUp);
    return () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      window.removeEventListener('pointercancel', onUp);
    };
  }, [drag, days.length, mode, onOpenEvent, onUpdateEventTime]);

  // Pointer listeners during drag-to-create on empty grid cells
  useEffect(() => {
    if (!createDrag) return;

    const onMove = (e: PointerEvent) => {
      const dy = e.clientY - createDrag.anchorY;
      const moved = createDrag.moved || Math.abs(dy) > 6;
      if (!moved) return;
      const currentMinutes = createDrag.anchorMinutes + (dy / HOUR_HEIGHT) * 60;
      setCreateDrag((prev) => (prev ? { ...prev, moved: true, currentMinutes } : null));
    };

    const onUp = () => {
      const finished = createDrag;
      setCreateDrag(null);
      if (!finished.moved) {
        const startMin = Math.max(0, Math.min(23 * 60 + 30, snapMinutesTo15(finished.anchorMinutes)));
        const start = new Date(
          finished.day.getFullYear(),
          finished.day.getMonth(),
          finished.day.getDate(),
          0,
          startMin,
          0,
        );
        const end = new Date(start.getTime() + 60 * 60_000);
        onCreateAt(start, end);
        return;
      }
      const { start, end } = computeDragCreateRange(
        finished.day,
        finished.anchorMinutes,
        finished.currentMinutes,
      );
      onCreateAt(start, end);
    };

    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    window.addEventListener('pointercancel', onUp);
    return () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      window.removeEventListener('pointercancel', onUp);
    };
  }, [createDrag, onCreateAt]);

  const startDrag = (
    e: ReactPointerEvent,
    kind: 'move' | 'resize',
    event: CalendarEvent,
    dayIndex: number,
  ) => {
    if (e.button !== 0) return;
    e.stopPropagation();

    const anchorRect = (e.currentTarget as HTMLElement).getBoundingClientRect();
    const editable = event.status === 'SCHEDULED' && canEditEvent(event, user, groups);
    if (!editable) {
      if (kind === 'move') {
        onOpenEvent(
          event.id,
          event.recurrenceInstanceStart || event.startTime,
          event,
          anchorRect,
        );
      }
      return;
    }

    const colWidth = colsContainerRef.current
      ? colsContainerRef.current.clientWidth / days.length
      : 160;
    const origEnd = new Date(event.endTime);

    setDrag({
      kind,
      event,
      originDayIndex: dayIndex,
      startX: e.clientX,
      startY: e.clientY,
      colWidth,
      moved: false,
      deltaDays: 0,
      deltaMinutes: 0,
      nextEndMinutes: origEnd.getHours() * 60 + origEnd.getMinutes(),
      anchorRect,
    });
  };

  const nowMinutes = now.getHours() * 60 + now.getMinutes();
  const nowTopPx = (nowMinutes / 60) * HOUR_HEIGHT;

  const gridColsClass = mode === 'day' ? 'grid-cols-1' : 'grid-cols-7';

  return (
    <div className="flex flex-1 flex-col overflow-hidden bg-surface select-none">
      {/* Header row with day labels */}
      <div className="flex shrink-0 border-b border-border bg-surface">
        <div className="w-14 shrink-0 border-r border-border" />
        <div className={`grid flex-1 ${gridColsClass}`}>
          {days.map((day) => {
            const isToday = isSameDay(day, now);
            return (
              <div
                key={day.toISOString()}
                className="flex flex-col items-center border-r border-border py-2 last:border-r-0"
              >
                <span className={`text-[11px] font-medium ${isToday ? 'text-primary' : 'text-muted'}`}>
                  {formatWeekdayShortVN(day)}
                </span>
                <span
                  className={`mt-0.5 flex h-8 w-8 items-center justify-center rounded-full text-sm font-semibold ${
                    isToday ? 'bg-primary text-white' : 'text-fg'
                  }`}
                >
                  {day.getDate()}
                </span>
              </div>
            );
          })}
        </div>
      </div>

      {/* Top Deadline Strip (keeps time grid clear) */}
      {deadlineTasks.length > 0 && (
        <div className="flex shrink-0 border-b border-border bg-bg/60">
          <div className="flex w-14 shrink-0 items-center justify-end border-r border-border pr-1.5 text-[9px] font-semibold uppercase text-muted">
            Hạn
          </div>
          <div className={`grid flex-1 ${gridColsClass} ${mode === 'week' ? 'min-w-[680px]' : ''}`}>
            {days.map((day) => {
              const dayTasks = deadlineTasks.filter(
                (t) => t.dueAt && isSameDay(new Date(t.dueAt), day),
              );
              return (
                <div
                  key={`dl-${day.toISOString()}`}
                  className="min-h-[26px] space-y-0.5 border-r border-border p-1 last:border-r-0"
                >
                  {dayTasks.map((t) => {
                    const overdue = isTaskOverdue(t);
                    const done = t.status === 'DONE';
                    return (
                      <button
                        key={t.id}
                        type="button"
                        onClick={() => onOpenTask?.(t.id)}
                        title={`Hạn: ${t.title}`}
                        className={`flex w-full items-center gap-1 truncate rounded px-1.5 py-0.5 text-left text-[10px] font-semibold transition hover:brightness-95 ${
                          overdue
                            ? 'bg-rose-500/15 text-rose-700 dark:text-rose-300'
                            : done
                              ? 'bg-emerald-500/12 text-emerald-700 line-through opacity-75 dark:text-emerald-300'
                              : 'bg-amber-500/15 text-amber-800 dark:text-amber-300'
                        }`}
                      >
                        <CheckSquare className="h-2.5 w-2.5 shrink-0" />
                        <span className="truncate">{t.title}</span>
                      </button>
                    );
                  })}
                </div>
              );
            })}
          </div>
        </div>
      )}

      {/* Scrollable 24h grid */}
      <div ref={scrollRef} className="relative flex flex-1 overflow-y-auto overflow-x-auto">
        {/* Hour gutter */}
        <div
          className="relative w-14 shrink-0 border-r border-border bg-surface"
          style={{ height: `${24 * HOUR_HEIGHT}px` }}
        >
          {HOURS.map((h) => (
            <div
              key={h}
              className="absolute right-2 -translate-y-2 text-[10px] font-medium text-muted"
              style={{ top: `${h * HOUR_HEIGHT}px` }}
            >
              {h === 0 ? '' : `${pad2(h)}:00`}
            </div>
          ))}
        </div>

        {/* Day columns */}
        <div
          ref={colsContainerRef}
          className={`relative grid flex-1 ${gridColsClass} ${mode === 'week' ? 'min-w-[680px]' : ''}`}
          style={{ height: `${24 * HOUR_HEIGHT}px` }}
        >
          {days.map((day, dayIndex) => {
            const isToday = isSameDay(day, now);
            const dayEvents = events.filter((ev) => {
              const s = new Date(ev.startTime);
              const e = new Date(ev.endTime);
              const ds = startOfDay(day).getTime();
              const de = ds + 86_400_000;
              return s.getTime() < de && e.getTime() > ds;
            });
            const positioned = layoutOverlappingEvents(dayEvents, day);

            return (
              <div
                key={day.toISOString()}
                onPointerDown={(e) => {
                  if (e.button !== 0) return;
                  const rect = e.currentTarget.getBoundingClientRect();
                  const offsetY = e.clientY - rect.top;
                  const anchorMinutes = Math.max(0, Math.min(1440, (offsetY / HOUR_HEIGHT) * 60));
                  setCreateDrag({
                    dayIndex,
                    day,
                    anchorY: e.clientY,
                    anchorMinutes,
                    currentMinutes: anchorMinutes,
                    moved: false,
                  });
                }}
                className="relative cursor-crosshair border-r border-border last:border-r-0"
              >
                {/* Hour lines */}
                {HOURS.map((h) => (
                  <div
                    key={h}
                    className="pointer-events-none absolute inset-x-0 border-t border-border/60"
                    style={{ top: `${h * HOUR_HEIGHT}px`, height: `${HOUR_HEIGHT}px` }}
                  />
                ))}

                {/* Drag-to-create preview block */}
                {createDrag && createDrag.dayIndex === dayIndex && createDrag.moved && (() => {
                  const preview = computeDragCreateRange(
                    day,
                    createDrag.anchorMinutes,
                    createDrag.currentMinutes,
                  );
                  const topPx = (preview.startMinutes / 60) * HOUR_HEIGHT;
                  const heightPx = Math.max(18, ((preview.endMinutes - preview.startMinutes) / 60) * HOUR_HEIGHT);
                  return (
                    <div
                      className="pointer-events-none absolute inset-x-1 z-30 rounded-lg border-2 border-dashed border-primary bg-primary/15 px-2 py-1 text-[11px] font-semibold text-primary"
                      style={{ top: `${topPx}px`, height: `${heightPx}px` }}
                    >
                      <span className="ta-tabular">
                        {pad2(Math.floor(preview.startMinutes / 60))}:{pad2(preview.startMinutes % 60)} –{' '}
                        {pad2(Math.floor(preview.endMinutes / 60))}:{pad2(preview.endMinutes % 60)}
                      </span>
                    </div>
                  );
                })()}

                {/* Current time indicator */}
                {isToday && (
                  <div
                    className="pointer-events-none absolute inset-x-0 z-20 flex items-center"
                    style={{ top: `${nowTopPx}px` }}
                  >
                    <span className="-ml-1.5 h-2.5 w-2.5 rounded-full bg-danger" />
                    <div className="h-[2px] flex-1 bg-danger" />
                  </div>
                )}

                {/* Event blocks */}
                {positioned.map((item) => {
                  const ev = item.event;
                  const evKey = getEventKey(ev);
                  const editable = ev.status === 'SCHEDULED' && canEditEvent(ev, user, groups);
                  const isBeingDragged = drag != null && getEventKey(drag.event) === evKey && drag.moved;
                  const widthPct = 100 / item.totalColumns;
                  const leftPct = item.column * widthPct;

                  let previewTopPx = (item.topPct / 100) * 24 * HOUR_HEIGHT;
                  let previewHeightPx = Math.max(22, (item.heightPct / 100) * 24 * HOUR_HEIGHT);
                  let previewLeftStyle = `calc(${leftPct}% + 2px)`;

                  if (isBeingDragged && drag) {
                    if (drag.kind === 'move') {
                      previewTopPx += (drag.deltaMinutes / 60) * HOUR_HEIGHT;
                      previewLeftStyle = `calc(${leftPct}% + ${drag.deltaDays * 100}% + 2px)`;
                    } else {
                      const nextHeight = ((drag.nextEndMinutes - item.startMinutes) / 60) * HOUR_HEIGHT;
                      previewHeightPx = Math.max(18, nextHeight);
                    }
                  }

                  const hasMeetingLink = resolveMeetingLink(ev.meetingUrl, ev.location) != null;
                  return (
                    <div
                      key={evKey}
                      onPointerDown={(e) => startDrag(e, 'move', ev, dayIndex)}
                      onClick={(e) => e.stopPropagation()}
                      style={{
                        top: `${previewTopPx}px`,
                        height: `${previewHeightPx}px`,
                        left: previewLeftStyle,
                        width: `calc(${widthPct}% - 4px)`,
                        zIndex: isBeingDragged ? 40 : 10,
                        '--ev-color': ev.color || '#2563EB',
                      } as React.CSSProperties}
                      className={`ta-event-soft group absolute flex flex-col overflow-hidden rounded-lg px-2 py-1 shadow-xs transition-shadow hover:shadow-md ${
                        ev.status === 'CANCELLED' ? 'opacity-45 line-through' : ''
                      } ${isBeingDragged ? 'opacity-95 shadow-xl ring-2 ring-primary' : ''} ${
                        editable ? 'cursor-grab active:cursor-grabbing' : 'cursor-pointer'
                      }`}
                    >
                      <div className="ta-event-accent-text flex items-center gap-1 truncate text-xs font-semibold leading-tight">
                        {ev.recurring && (
                          <span
                            className="shrink-0 opacity-85"
                            title={formatRecurrenceSummaryVN(ev.recurrenceRule)}
                          >
                            <Repeat className="h-3 w-3" />
                          </span>
                        )}
                        {ev.linkedTaskId != null && (
                          <span
                            className="shrink-0 opacity-90"
                            title={`Time-block: ${ev.linkedTaskTitle || 'Công việc'}`}
                          >
                            <CheckSquare className="h-3 w-3" />
                          </span>
                        )}
                        {hasMeetingLink && (
                          <span className="shrink-0 opacity-90" title="Có link họp trực tuyến">
                            <Video className="h-3 w-3" />
                          </span>
                        )}
                        <span className="truncate">{ev.title}</span>
                      </div>
                      {previewHeightPx >= 34 && (
                        <div className="ta-tabular truncate text-[10px] text-muted">
                          {formatTimeVN(ev.startTime)} – {formatTimeVN(ev.endTime)}
                        </div>
                      )}
                      {previewHeightPx >= 52 && ev.location && (
                        <div className="truncate text-[10px] text-muted/85">{ev.location}</div>
                      )}

                      {editable && (
                        <div
                          onPointerDown={(e) => startDrag(e, 'resize', ev, dayIndex)}
                          className="absolute inset-x-0 bottom-0 h-2 cursor-ns-resize touch-none bg-transparent transition group-hover:bg-primary/20"
                          title="Kéo để thay đổi thời lượng"
                        />
                      )}
                    </div>
                  );
                })}
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}
