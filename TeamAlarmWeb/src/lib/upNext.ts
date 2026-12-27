import type { CalendarEvent } from '../types/api';
import { type ResolvedMeetingLink, resolveMeetingLink } from './meetingLink';

export type UpNextStatus = 'LIVE' | 'IMMINENT' | 'UPCOMING';

export interface UpNextResult {
  event: CalendarEvent;
  status: UpNextStatus;
  /** Ms until start (for UPCOMING/IMMINENT) or ms until end (for LIVE). */
  remainingMs: number;
  meetingLink: ResolvedMeetingLink | null;
  showJoinButton: boolean;
}

const MAX_LOOKAHEAD_MS = 24 * 60 * 60_000;
const IMMINENT_MS = 15 * 60_000;
const JOIN_WINDOW_MS = 10 * 60_000;

export function selectUpNextEvent(
  events: Iterable<CalendarEvent>,
  now: Date = new Date(),
): UpNextResult | null {
  const nowMs = now.getTime();
  const maxStartMs = nowMs + MAX_LOOKAHEAD_MS;

  let bestLive: { ev: CalendarEvent; endMs: number } | null = null;
  let bestUpcoming: { ev: CalendarEvent; startMs: number } | null = null;

  for (const ev of events) {
    if (!ev || ev.status === 'CANCELLED') continue;
    if (ev.currentUserRsvp === 'DECLINED') continue;

    const startMs = new Date(ev.startTime).getTime();
    const endMs = new Date(ev.endTime).getTime();
    if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs <= nowMs) continue;

    if (startMs <= nowMs && endMs > nowMs) {
      if (!bestLive || endMs < bestLive.endMs) {
        bestLive = { ev, endMs };
      }
      continue;
    }

    if (startMs > nowMs && startMs <= maxStartMs) {
      if (!bestUpcoming || startMs < bestUpcoming.startMs) {
        bestUpcoming = { ev, startMs };
      }
    }
  }

  if (bestLive) {
    const meetingLink = resolveMeetingLink(bestLive.ev.meetingUrl, bestLive.ev.location);
    return {
      event: bestLive.ev,
      status: 'LIVE',
      remainingMs: Math.max(0, bestLive.endMs - nowMs),
      meetingLink,
      showJoinButton: meetingLink != null,
    };
  }

  if (bestUpcoming) {
    const remainingMs = Math.max(0, bestUpcoming.startMs - nowMs);
    const meetingLink = resolveMeetingLink(bestUpcoming.ev.meetingUrl, bestUpcoming.ev.location);
    return {
      event: bestUpcoming.ev,
      status: remainingMs <= IMMINENT_MS ? 'IMMINENT' : 'UPCOMING',
      remainingMs,
      meetingLink,
      showJoinButton: meetingLink != null && remainingMs <= JOIN_WINDOW_MS,
    };
  }

  return null;
}

export function formatCountdownShort(ms: number): string {
  const totalSec = Math.max(0, Math.ceil(ms / 1000));
  if (totalSec < 60) return `${totalSec}s`;
  const totalMin = Math.floor(totalSec / 60);
  if (totalMin < 60) {
    const sec = totalSec % 60;
    return totalMin < 10 ? `${totalMin}:${String(sec).padStart(2, '0')}` : `${totalMin}p`;
  }
  const hrs = Math.floor(totalMin / 60);
  const mins = totalMin % 60;
  return mins > 0 ? `${hrs}g ${mins}p` : `${hrs}g`;
}

export function formatCountdownClock(ms: number): string {
  const totalSec = Math.max(0, Math.ceil(ms / 1000));
  const hrs = Math.floor(totalSec / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;
  if (hrs > 0) {
    return `${hrs}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
  }
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}
