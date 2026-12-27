import type { CalendarEvent, TaskItem } from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { TimeGridView } from './TimeGridView';
import { MonthView } from './MonthView';
import { AgendaView } from './AgendaView';

interface CalendarGridProps {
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

export function CalendarGrid({
  events,
  deadlineTasks = [],
  onCreateAt,
  onOpenEvent,
  onOpenTask,
  onUpdateEventTime,
}: CalendarGridProps) {
  const viewMode = useAppStore((s) => s.viewMode);
  const anchorDate = useAppStore((s) => s.anchorDate);

  if (viewMode === 'month') {
    return (
      <MonthView
        anchorDate={anchorDate}
        events={events}
        deadlineTasks={deadlineTasks}
        onCreateAt={onCreateAt}
        onOpenEvent={onOpenEvent}
        onOpenTask={onOpenTask}
        onMoveEvent={onUpdateEventTime}
      />
    );
  }

  if (viewMode === 'agenda') {
    return (
      <AgendaView
        events={events}
        deadlineTasks={deadlineTasks}
        onOpenEvent={onOpenEvent}
        onOpenTask={onOpenTask}
        onCreateEvent={() => onCreateAt(new Date(), new Date(Date.now() + 3600_000))}
      />
    );
  }

  return (
    <TimeGridView
      mode={viewMode}
      anchorDate={anchorDate}
      events={events}
      deadlineTasks={deadlineTasks}
      onCreateAt={onCreateAt}
      onOpenEvent={onOpenEvent}
      onOpenTask={onOpenTask}
      onUpdateEventTime={onUpdateEventTime}
    />
  );
}
