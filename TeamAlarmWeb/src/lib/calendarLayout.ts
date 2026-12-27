import type { CalendarEvent, CalendarViewMode } from '../types/api';
import { addDays, startOfDay, startOfWeekMonday } from './dateUtils';

export interface PositionedEvent {
  event: CalendarEvent;
  column: number;
  totalColumns: number;
  topPct: number;
  heightPct: number;
  startMinutes: number;
  endMinutes: number;
}

export function getVisibleRange(viewMode: CalendarViewMode, anchorDate: Date): { from: Date; to: Date } {
  const anchor = startOfDay(anchorDate);
  if (viewMode === 'day') {
    return { from: anchor, to: addDays(anchor, 1) };
  }
  if (viewMode === 'week') {
    const from = startOfWeekMonday(anchor);
    return { from, to: addDays(from, 7) };
  }
  if (viewMode === 'month') {
    const firstOfMonth = new Date(anchor.getFullYear(), anchor.getMonth(), 1);
    const from = startOfWeekMonday(firstOfMonth);
    const lastOfMonth = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 0);
    const endDow = (lastOfMonth.getDay() + 6) % 7;
    const neededDays = Math.round((lastOfMonth.getTime() - from.getTime()) / 86_400_000) + 1 + (6 - endDow);
    const totalDays = Math.max(35, Math.ceil(neededDays / 7) * 7);
    return { from, to: addDays(from, totalDays) };
  }
  // agenda: 30 ngày kể từ đầu ngày anchor
  return { from: anchor, to: addDays(anchor, 30) };
}

export function snapMinutesTo15(minutes: number): number {
  return Math.round(minutes / 15) * 15;
}

export function computeMovedRange(
  startIso: string,
  endIso: string,
  deltaDays: number,
  deltaMinutes: number,
): { startTime: Date; endTime: Date } {
  const origStart = new Date(startIso);
  const origEnd = new Date(endIso);
  const durationMs = Math.max(15 * 60_000, origEnd.getTime() - origStart.getTime());
  const nextStart = new Date(origStart.getTime());
  nextStart.setDate(nextStart.getDate() + deltaDays);
  nextStart.setMinutes(nextStart.getMinutes() + deltaMinutes);
  const nextEnd = new Date(nextStart.getTime() + durationMs);
  return { startTime: nextStart, endTime: nextEnd };
}

export function computeResizedEnd(startIso: string, newEndMinutesOfDay: number): Date {
  const start = new Date(startIso);
  const dayStart = startOfDay(start);
  const clampedMin = Math.min(24 * 60, Math.max(0, newEndMinutesOfDay));
  const candidate = new Date(dayStart.getTime() + clampedMin * 60_000);
  const minEnd = new Date(start.getTime() + 15 * 60_000);
  return candidate.getTime() < minEnd.getTime() ? minEnd : candidate;
}

export function layoutOverlappingEvents(dayEvents: CalendarEvent[], day: Date): PositionedEvent[] {
  const dayStartMs = startOfDay(day).getTime();
  const dayEndMs = dayStartMs + 24 * 60 * 60_000;

  interface Segment {
    event: CalendarEvent;
    startMin: number;
    endMin: number;
    col: number;
  }

  const segments: Segment[] = dayEvents
    .map((event) => {
      const s = new Date(event.startTime).getTime();
      const e = new Date(event.endTime).getTime();
      const clampedStart = Math.max(dayStartMs, s);
      const clampedEnd = Math.min(dayEndMs, Math.max(e, s + 15 * 60_000));
      if (clampedEnd <= dayStartMs || clampedStart >= dayEndMs) return null;
      const startMin = (clampedStart - dayStartMs) / 60_000;
      const endMin = Math.max(startMin + 15, (clampedEnd - dayStartMs) / 60_000);
      return { event, startMin, endMin, col: 0 };
    })
    .filter((s): s is Segment => s !== null)
    .sort((a, b) => a.startMin - b.startMin || b.endMin - a.endMin);

  if (segments.length === 0) return [];

  // Chia thành các cụm (cluster) giao nhau liên thông
  const results: PositionedEvent[] = [];
  let cluster: Segment[] = [];
  let clusterEnd = -1;

  const flushCluster = () => {
    if (cluster.length === 0) return;
    const colEnds: number[] = [];
    for (const seg of cluster) {
      let placed = false;
      for (let c = 0; c < colEnds.length; c++) {
        if (colEnds[c] <= seg.startMin) {
          seg.col = c;
          colEnds[c] = seg.endMin;
          placed = true;
          break;
        }
      }
      if (!placed) {
        seg.col = colEnds.length;
        colEnds.push(seg.endMin);
      }
    }
    const totalColumns = colEnds.length;
    for (const seg of cluster) {
      results.push({
        event: seg.event,
        column: seg.col,
        totalColumns,
        topPct: (seg.startMin / 1440) * 100,
        heightPct: Math.max(((seg.endMin - seg.startMin) / 1440) * 100, 1.5),
        startMinutes: seg.startMin,
        endMinutes: seg.endMin,
      });
    }
    cluster = [];
    clusterEnd = -1;
  };

  for (const seg of segments) {
    if (cluster.length > 0 && seg.startMin >= clusterEnd) {
      flushCluster();
    }
    cluster.push(seg);
    clusterEnd = Math.max(clusterEnd, seg.endMin);
  }
  flushCluster();

  return results;
}
