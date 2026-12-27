import { useCallback, useEffect, useMemo, useState } from 'react';
import { Plus } from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { wsClient } from '../lib/wsClient';
import { getVisibleRange } from '../lib/calendarLayout';
import { toIsoWithLocalOffset } from '../lib/dateUtils';
import { performEventTimeChange } from '../lib/eventActions';
import { CalendarGrid } from '../components/calendar/CalendarGrid';
import { RecurrenceScopeModal } from '../components/calendar/RecurrenceScopeModal';
import { PageTransition } from '../components/motion/MotionPrimitives';
import type { CalendarEvent, RecurrenceEditScope, TaskItem } from '../types/api';

interface CalendarPageProps {
  onCreateAt: (start?: Date, end?: Date) => void;
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onOpenTask?: (taskId: number) => void;
}

export function CalendarPage({ onCreateAt, onOpenEvent, onOpenTask }: CalendarPageProps) {
  const viewMode = useAppStore((s) => s.viewMode);
  const anchorDate = useAppStore((s) => s.anchorDate);
  const eventsMap = useAppStore((s) => s.events);
  const tasksMap = useAppStore((s) => s.tasks);
  const showTaskDeadlinesOnCalendar = useAppStore((s) => s.showTaskDeadlinesOnCalendar);
  const showPersonal = useAppStore((s) => s.showPersonal);
  const includeCancelled = useAppStore((s) => s.includeCancelled);
  const hiddenGroupIds = useAppStore((s) => s.hiddenGroupIds);
  const replaceEvents = useAppStore((s) => s.replaceEvents);
  const mergeTasks = useAppStore((s) => s.mergeTasks);
  const setLastSyncAt = useAppStore((s) => s.setLastSyncAt);
  const wsStatus = useAppStore((s) => s.wsStatus);

  const loadEvents = useCallback(async () => {
    const range = getVisibleRange(viewMode, anchorDate);
    try {
      const resp = await wsClient.request<{ events: CalendarEvent[] }>('CALENDAR_UNIFIED', {
        from: toIsoWithLocalOffset(range.from),
        to: toIsoWithLocalOffset(range.to),
        includeCancelled: true,
      });
      replaceEvents(resp.data.events || []);
      if (resp.serverTime) setLastSyncAt(resp.serverTime);

      if (showTaskDeadlinesOnCalendar) {
        const taskResp = await wsClient.request<{ tasks: TaskItem[] }>('TASK_LIST', {
          scope: 'ALL',
          dueFrom: toIsoWithLocalOffset(range.from),
          dueTo: toIsoWithLocalOffset(range.to),
        });
        // Merge (non-destructive) so browsing other months never wipes overdue/today tasks from TodayPage
        mergeTasks(taskResp.data.tasks || []);
      }
    } catch {
      // handled silently if reconnecting
    }
  }, [viewMode, anchorDate, replaceEvents, mergeTasks, setLastSyncAt, showTaskDeadlinesOnCalendar]);

  useEffect(() => {
    if (wsStatus === 'CONNECTED') {
      void loadEvents();
    }
  }, [loadEvents, wsStatus]);

  const filteredEvents = useMemo(() => {
    const list: CalendarEvent[] = [];
    for (const ev of eventsMap.values()) {
      if (!includeCancelled && ev.status === 'CANCELLED') continue;
      if (ev.groupId == null) {
        if (!showPersonal) continue;
      } else if (hiddenGroupIds.has(Number(ev.groupId))) {
        continue;
      }
      list.push(ev);
    }
    return list;
  }, [eventsMap, includeCancelled, showPersonal, hiddenGroupIds]);

  const filteredDeadlineTasks = useMemo(() => {
    if (!showTaskDeadlinesOnCalendar) return [];
    const list: TaskItem[] = [];
    for (const t of tasksMap.values()) {
      if (!t.dueAt || t.status === 'CANCELLED') continue;
      if (t.groupId == null) {
        if (!showPersonal) continue;
      } else if (hiddenGroupIds.has(Number(t.groupId))) {
        continue;
      }
      list.push(t);
    }
    return list;
  }, [tasksMap, showTaskDeadlinesOnCalendar, showPersonal, hiddenGroupIds]);

  const [pendingDrag, setPendingDrag] = useState<{
    event: CalendarEvent;
    nextStart: Date;
    nextEnd: Date;
  } | null>(null);

  const handleUpdateEventTime = useCallback(
    async (event: CalendarEvent, nextStart: Date, nextEnd: Date) => {
      if (event.recurring) {
        setPendingDrag({ event, nextStart, nextEnd });
        return;
      }
      await performEventTimeChange(event, nextStart, nextEnd, wsClient, useAppStore.getState());
    },
    [],
  );

  const handleConfirmRecurringDrag = useCallback(
    async (scope: RecurrenceEditScope) => {
      if (!pendingDrag) return;
      const { event, nextStart, nextEnd } = pendingDrag;
      setPendingDrag(null);
      await performEventTimeChange(event, nextStart, nextEnd, wsClient, useAppStore.getState(), {
        editScope: scope,
        occurrenceStart: event.recurrenceInstanceStart || event.startTime,
      });
      await loadEvents();
    },
    [pendingDrag, loadEvents],
  );

  return (
    <PageTransition className="relative flex min-h-0 flex-1 flex-col overflow-hidden">
      <CalendarGrid
        events={filteredEvents}
        deadlineTasks={filteredDeadlineTasks}
        onCreateAt={(start, end) => onCreateAt(start, end)}
        onOpenEvent={onOpenEvent}
        onOpenTask={onOpenTask}
        onUpdateEventTime={handleUpdateEventTime}
      />

      <RecurrenceScopeModal
        open={pendingDrag != null}
        actionLabel="Dời lịch"
        eventTitle={pendingDrag?.event.title}
        occurrenceStart={pendingDrag?.event.recurrenceInstanceStart || pendingDrag?.event.startTime}
        onCancel={() => setPendingDrag(null)}
        onConfirm={handleConfirmRecurringDrag}
      />

      {/* Mobile floating create button positioned cleanly above BottomNav */}
      <button
        type="button"
        onClick={() => onCreateAt()}
        className="ta-btn-primary fixed bottom-20 right-4 z-30 flex h-12 w-12 items-center justify-center rounded-full lg:hidden"
        aria-label="Tạo lịch hẹn mới"
      >
        <Plus className="h-5 w-5" />
      </button>
    </PageTransition>
  );
}
