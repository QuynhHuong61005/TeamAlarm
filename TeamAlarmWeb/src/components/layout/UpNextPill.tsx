import { useEffect, useMemo, useState } from 'react';
import { Clock, Video, X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { openMeetingLinkExternal } from '../../lib/meetingLink';
import { formatCountdownShort, selectUpNextEvent } from '../../lib/upNext';
import type { CalendarEvent } from '../../types/api';

interface UpNextProps {
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
}

function useUpNextData() {
  const upcomingEvents = useAppStore((s) => s.upcomingEvents);
  const showPersonal = useAppStore((s) => s.showPersonal);
  const hiddenGroupIds = useAppStore((s) => s.hiddenGroupIds);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const visibleEvents = useMemo(() => {
    const out: CalendarEvent[] = [];
    for (const ev of upcomingEvents.values()) {
      if (ev.groupId == null) {
        if (!showPersonal) continue;
      } else if (hiddenGroupIds.has(Number(ev.groupId))) {
        continue;
      }
      out.push(ev);
    }
    return out;
  }, [upcomingEvents, showPersonal, hiddenGroupIds]);

  const upNext = useMemo(() => selectUpNextEvent(visibleEvents, new Date(nowMs)), [visibleEvents, nowMs]);

  useEffect(() => {
    const intervalMs =
      upNext && (upNext.status === 'LIVE' || upNext.remainingMs < 60 * 60_000) ? 1000 : 30_000;
    const timer = window.setInterval(() => setNowMs(Date.now()), intervalMs);
    return () => window.clearInterval(timer);
  }, [upNext?.status, upNext != null && upNext.remainingMs < 60 * 60_000]);

  return upNext;
}

export function UpNextPill({ onOpenEvent }: UpNextProps) {
  const upNext = useUpNextData();
  if (!upNext) return null;

  const { event, status, remainingMs, meetingLink, showJoinButton } = upNext;
  const isLive = status === 'LIVE';
  const isImminent = status === 'IMMINENT';

  const toneClass = isLive
    ? 'border-emerald-500/40 bg-emerald-500/10 text-emerald-800 dark:text-emerald-200'
    : isImminent
      ? 'border-amber-500/45 bg-amber-500/12 text-amber-900 dark:text-amber-200'
      : 'border-border bg-surface-2/80 text-fg hover:bg-surface-2';

  const dotClass = isLive
    ? 'bg-emerald-500 animate-pulse'
    : isImminent
      ? 'bg-amber-500 animate-pulse'
      : 'bg-primary';

  const countdownLabel = isLive
    ? `Đang họp · còn ${formatCountdownShort(remainingMs)}`
    : `${formatCountdownShort(remainingMs)} nữa`;

  return (
    <div
      className={`hidden min-w-0 shrink items-center gap-1.5 overflow-hidden rounded-full border py-1 pl-2.5 pr-1.5 text-xs transition xl:flex xl:max-w-[230px] 2xl:max-w-[320px] ${toneClass}`}
    >
      <button
        type="button"
        onClick={(e) => {
          onOpenEvent(
            event.id,
            event.recurrenceInstanceStart || event.startTime,
            event,
            e.currentTarget.getBoundingClientRect(),
          );
        }}
        className="flex min-w-0 flex-1 items-center gap-1.5 overflow-hidden text-left"
        title={`${event.title} — ${countdownLabel}`}
      >
        <span className={`h-2 w-2 shrink-0 rounded-full ${dotClass}`} />
        <span className="ta-tabular shrink-0 font-semibold">{countdownLabel}</span>
        <span className="truncate opacity-80">{event.title}</span>
      </button>

      {showJoinButton && meetingLink && (
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            openMeetingLinkExternal(meetingLink.url);
          }}
          className="inline-flex shrink-0 items-center gap-1 rounded-full bg-primary px-2.5 py-0.5 text-[11px] font-semibold text-white transition hover:bg-primary-hover"
          title={`Mở ${meetingLink.label}`}
        >
          <Video className="h-3 w-3" />
          Vào họp
        </button>
      )}
    </div>
  );
}

export function UpNextMobileStrip({
  onOpenEvent,
  hiddenOnPage,
}: UpNextProps & { hiddenOnPage?: boolean }) {
  const upNext = useUpNextData();
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);

  if (hiddenOnPage || !upNext) return null;

  const currentKey = `${upNext.event.id}:${upNext.event.startTime}`;
  if (dismissedKey === currentKey) return null;

  const { event, status, remainingMs, meetingLink, showJoinButton } = upNext;
  const isLive = status === 'LIVE';
  const isImminent = status === 'IMMINENT';

  return (
    <div
      className={`flex shrink-0 items-center gap-2 border-b px-3 py-1.5 text-xs xl:hidden ${
        isLive
          ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-900 dark:text-emerald-200'
          : isImminent
            ? 'border-amber-500/30 bg-amber-500/10 text-amber-900 dark:text-amber-200'
            : 'border-border bg-surface-2/70 text-fg'
      }`}
    >
      <button
        type="button"
        onClick={(e) =>
          onOpenEvent(
            event.id,
            event.recurrenceInstanceStart || event.startTime,
            event,
            e.currentTarget.getBoundingClientRect(),
          )
        }
        className="flex min-w-0 flex-1 items-center gap-1.5 text-left"
      >
        <Clock className="h-3.5 w-3.5 shrink-0 opacity-80" />
        <span className="ta-tabular shrink-0 font-semibold">
          {isLive ? `Live · ${formatCountdownShort(remainingMs)}` : formatCountdownShort(remainingMs)}
        </span>
        <span className="truncate opacity-85">· {event.title}</span>
      </button>

      {showJoinButton && meetingLink && (
        <button
          type="button"
          onClick={() => openMeetingLinkExternal(meetingLink.url)}
          className="inline-flex shrink-0 items-center gap-1 rounded-full bg-primary px-2.5 py-0.5 text-[11px] font-semibold text-white"
        >
          <Video className="h-3 w-3" />
          Vào họp
        </button>
      )}

      <button
        type="button"
        onClick={() => setDismissedKey(currentKey)}
        className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full opacity-60 hover:bg-black/10 hover:opacity-100"
        aria-label="Ẩn thanh nhắc tiếp theo"
      >
        <X className="h-3.5 w-3.5" />
      </button>
    </div>
  );
}
