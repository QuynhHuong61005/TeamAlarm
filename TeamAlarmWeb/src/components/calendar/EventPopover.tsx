import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import {
  BellRing,
  CalendarX2,
  Check,
  CheckCircle2,
  Clock,
  Download,
  Edit3,
  HelpCircle,
  Loader2,
  MapPin,
  Repeat,
  Send,
  Timer,
  Trash2,
  Users,
  Video,
  X,
} from 'lucide-react';
import type {
  AlarmEventStatusResponse,
  AlarmFiringSummary,
  AlarmRecipientItem,
  CalendarEvent,
  RecurrenceEditScope,
  RsvpStatus,
} from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { computeEventFocusMinutes, useFocusStore } from '../../store/useFocusStore';
import { openMeetingLinkExternal, resolveMeetingLink } from '../../lib/meetingLink';
import { formatRecurrenceSummaryVN } from '../../lib/recurrence';
import { formatDateVN, formatTimeVN } from '../../lib/dateUtils';
import {
  RSVP_LABELS,
  canEditEvent,
  canHardDeleteEvent,
} from '../../lib/permissions';
import { wsClient, WsApiError } from '../../lib/wsClient';
import { RecurrenceScopeModal } from './RecurrenceScopeModal';
import { UserAvatar } from '../common/UserAvatar';

interface EventPopoverProps {
  open: boolean;
  event: CalendarEvent | null;
  occurrenceStart?: string | null;
  anchorRect?: DOMRect | null;
  onClose: () => void;
  onEdit: (event: CalendarEvent, occurrenceStart?: string | null) => void;
  onChanged: () => Promise<void>;
  onReloadEvent: (eventId: number) => Promise<CalendarEvent | null>;
}

const POPOVER_WIDTH = 340;
const POPOVER_MARGIN = 12;

export function EventPopover({
  open,
  event,
  occurrenceStart,
  anchorRect,
  onClose,
  onEdit,
  onChanged,
  onReloadEvent,
}: EventPopoverProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const eventAlarmRosters = useAppStore((s) => s.eventAlarmRosters);
  const updateAlarmRoster = useAppStore((s) => s.updateAlarmRoster);
  const pushToast = useAppStore((s) => s.pushToast);
  const startFocus = useFocusStore((s) => s.startFocus);

  const cardRef = useRef<HTMLDivElement>(null);
  const [coords, setCoords] = useState<{ top: number; left: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const [rsvp, setRsvp] = useState<RsvpStatus | null>(null);
  const [scopePrompt, setScopePrompt] = useState<'cancel' | 'delete' | null>(null);
  const [alarmFiring, setAlarmFiring] = useState<AlarmFiringSummary | null>(null);
  const [rosterLocal, setRosterLocal] = useState<AlarmRecipientItem[]>([]);
  const [pingingId, setPingingId] = useState<number | null>(null);

  useEffect(() => {
    setRsvp(event?.currentUserRsvp ?? null);
  }, [event?.id, event?.currentUserRsvp]);

  useEffect(() => {
    if (!open || !event || event.groupId == null) {
      setAlarmFiring(null);
      setRosterLocal([]);
      return;
    }
    let active = true;
    const occParam = occurrenceStart || event.recurrenceInstanceStart || event.startTime;
    wsClient
      .request<AlarmEventStatusResponse>('ALARM_EVENT_STATUS', {
        eventId: event.id,
        occurrenceStart: occParam,
      })
      .then((resp) => {
        if (!active) return;
        const firing = resp.data?.firing || null;
        const roster = resp.data?.teamRoster || [];
        setAlarmFiring(firing);
        setRosterLocal(roster);
        if (firing) updateAlarmRoster(firing.id, roster);
      })
      .catch(() => {
        if (active) {
          setAlarmFiring(null);
          setRosterLocal([]);
        }
      });
    return () => {
      active = false;
    };
  }, [open, event?.id, event?.groupId, occurrenceStart, updateAlarmRoster]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !scopePrompt) {
        onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, scopePrompt, onClose]);

  useLayoutEffect(() => {
    if (!open || typeof window === 'undefined') {
      setCoords(null);
      return;
    }
    if (window.innerWidth < 640) {
      setCoords(null);
      return;
    }

    const computeCoords = () => {
      const vw = window.innerWidth;
      const vh = window.innerHeight;
      const cardHeight = cardRef.current?.offsetHeight || 320;
      if (!anchorRect) {
        setCoords({
          top: Math.max(POPOVER_MARGIN, (vh - cardHeight) / 2),
          left: Math.max(POPOVER_MARGIN, (vw - POPOVER_WIDTH) / 2),
        });
        return;
      }

      let left = anchorRect.right + 10;
      if (left + POPOVER_WIDTH + POPOVER_MARGIN > vw) {
        left = anchorRect.left - POPOVER_WIDTH - 10;
      }
      if (left < POPOVER_MARGIN) {
        left = Math.max(POPOVER_MARGIN, Math.min(vw - POPOVER_WIDTH - POPOVER_MARGIN, anchorRect.left));
      }

      let top = anchorRect.top;
      if (top + cardHeight + POPOVER_MARGIN > vh) {
        top = Math.max(POPOVER_MARGIN, vh - cardHeight - POPOVER_MARGIN);
      }
      if (top < POPOVER_MARGIN) top = POPOVER_MARGIN;
      setCoords({ top, left });
    };

    computeCoords();
    const el = cardRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => computeCoords());
    ro.observe(el);
    return () => ro.disconnect();
  }, [open, anchorRect, event?.id, alarmFiring?.id]);

  if (!open || !event) return null;

  const isGroup = event.groupId != null;
  const editable = event.status === 'SCHEDULED' && canEditEvent(event, user, groups);
  const canDelete = canHardDeleteEvent(event, user, groups);
  const isRecurring = Boolean(event.recurring);
  const effectiveOcc = occurrenceStart || event.recurrenceInstanceStart || event.startTime;
  const meetingLink = resolveMeetingLink(event.meetingUrl, event.location);

  const roster: AlarmRecipientItem[] =
    alarmFiring != null && eventAlarmRosters.has(alarmFiring.id)
      ? eventAlarmRosters.get(alarmFiring.id) || rosterLocal
      : rosterLocal;
  const activeRoster = roster.filter((r) => r.state !== 'SUPERSEDED');
  const ackedCount = activeRoster.filter((r) => r.state === 'ACKED').length;

  const canPing =
    alarmFiring != null &&
    alarmFiring.status === 'ACTIVE' &&
    new Date(alarmFiring.occurrenceEnd).getTime() > Date.now() &&
    isGroup &&
    user != null &&
    (Number(event.createdBy) === Number(user.id) ||
      groups.get(Number(event.groupId))?.currentUserRole === 'OWNER' ||
      groups.get(Number(event.groupId))?.currentUserRole === 'ADMIN');

  const handleRsvp = async (next: RsvpStatus) => {
    setBusy(true);
    try {
      await wsClient.request('EVENT_RSVP', { eventId: event.id, rsvpStatus: next });
      setRsvp(next);
      await onReloadEvent(event.id);
      await onChanged();
      pushToast(`Đã phản hồi: ${RSVP_LABELS[next]}`, 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể phản hồi RSVP', 'error');
    } finally {
      setBusy(false);
    }
  };

  const handlePing = async (targetUserId: number, fullName: string) => {
    if (!alarmFiring) return;
    setPingingId(targetUserId);
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_PING', {
        firingId: alarmFiring.id,
        targetUserId,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        setRosterLocal(resp.data.teamRoster);
        updateAlarmRoster(alarmFiring.id, resp.data.teamRoster);
      }
      pushToast(`Đã nhắc khẩn ${fullName}.`, 'success');
    } catch (err) {
      pushToast(
        err instanceof WsApiError ? err.message : 'Không thể gửi nhắc lại lúc này',
        'warning',
      );
    } finally {
      setPingingId(null);
    }
  };

  const executeCancel = async (editScope?: RecurrenceEditScope) => {
    setBusy(true);
    try {
      const payload: Record<string, unknown> = {
        eventId: event.id,
        expectedVersion: event.version,
      };
      if (editScope) payload.editScope = editScope;
      if (isRecurring && effectiveOcc) payload.occurrenceStart = effectiveOcc;
      await wsClient.request('EVENT_CANCEL', payload);
      pushToast('Đã hủy lịch hẹn.', 'warning');
      await onChanged();
      onClose();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể hủy lịch hẹn', 'error');
    } finally {
      setBusy(false);
    }
  };

  const executeDelete = async (editScope?: RecurrenceEditScope) => {
    setBusy(true);
    try {
      const payload: Record<string, unknown> = { eventId: event.id };
      if (editScope) payload.editScope = editScope;
      if (isRecurring && effectiveOcc) payload.occurrenceStart = effectiveOcc;
      await wsClient.request('EVENT_DELETE', payload);
      pushToast('Đã xóa lịch hẹn.', 'info');
      await onChanged();
      onClose();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa lịch hẹn', 'error');
    } finally {
      setBusy(false);
    }
  };

  const displayStart = occurrenceStart || event.startTime;
  const durMs = Math.max(0, new Date(event.endTime).getTime() - new Date(event.startTime).getTime());
  const displayEnd = occurrenceStart
    ? new Date(new Date(occurrenceStart).getTime() + durMs).toISOString()
    : event.endTime;

  const isDesktopPositioned = coords != null;

  return (
    <div className="fixed inset-0 z-50">
      <div
        className="fixed inset-0 bg-black/25 sm:bg-transparent"
        onClick={onClose}
      />

      <div
        ref={cardRef}
        role="dialog"
        aria-modal="true"
        style={
          isDesktopPositioned
            ? { top: `${coords.top}px`, left: `${coords.left}px`, width: `${POPOVER_WIDTH}px` }
            : undefined
        }
        className={
          isDesktopPositioned
            ? 'ta-glass-strong animate-popover-in fixed z-10 max-h-[calc(100vh-24px)] overflow-y-auto rounded-2xl'
            : 'ta-glass-strong animate-sheet-in fixed inset-x-0 bottom-0 z-10 max-h-[85vh] overflow-y-auto rounded-t-3xl border-x-0 border-b-0'
        }
      >
        <div
          className="h-1.5 w-full"
          style={{ backgroundColor: event.color || '#2563EB' }}
        />

        <div className="space-y-3 p-4">
          {/* Header + quick action icons */}
          <div className="flex items-start justify-between gap-2">
            <div className="min-w-0 flex-1">
              <div className="flex flex-wrap items-center gap-1.5">
                {event.status === 'CANCELLED' && (
                  <span className="rounded-md bg-danger/15 px-1.5 py-0.5 text-[10px] font-semibold text-danger">
                    Đã hủy
                  </span>
                )}
                {isRecurring && (
                  <span className="inline-flex items-center gap-1 rounded-md bg-primary/10 px-1.5 py-0.5 text-[10px] font-medium text-primary">
                    <Repeat className="h-2.5 w-2.5" /> Lặp lại
                  </span>
                )}
              </div>
              <h3
                className={`mt-1 text-base font-bold leading-snug text-fg ${
                  event.status === 'CANCELLED' ? 'line-through opacity-70' : ''
                }`}
              >
                {event.title}
              </h3>
            </div>

            <div className="flex shrink-0 items-center gap-0.5">
              {editable && (
                <button
                  type="button"
                  onClick={() => {
                    onClose();
                    onEdit(event, occurrenceStart);
                  }}
                  className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                  title="Chỉnh sửa chi tiết"
                  aria-label="Chỉnh sửa"
                >
                  <Edit3 className="h-3.5 w-3.5" />
                </button>
              )}
              {editable && (
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    if (isRecurring) {
                      setScopePrompt('cancel');
                    } else if (window.confirm('Bạn muốn hủy lịch hẹn này?')) {
                      void executeCancel();
                    }
                  }}
                  className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-warning/15 hover:text-amber-600 disabled:opacity-50"
                  title="Hủy lịch hẹn"
                  aria-label="Hủy lịch"
                >
                  <CalendarX2 className="h-3.5 w-3.5" />
                </button>
              )}
              {canDelete && (
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    if (isRecurring) {
                      setScopePrompt('delete');
                    } else if (window.confirm('Xóa vĩnh viễn sự kiện này? Thao tác không thể hoàn tác.')) {
                      void executeDelete();
                    }
                  }}
                  className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-danger/12 hover:text-danger disabled:opacity-50"
                  title="Xóa sự kiện"
                  aria-label="Xóa"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              )}
              <button
                type="button"
                onClick={onClose}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                aria-label="Đóng"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>

          {/* Meta details */}
          <div className="space-y-1.5 text-xs text-muted">
            <div className="flex items-center gap-2 text-fg">
              <Clock className="h-3.5 w-3.5 shrink-0 text-primary" />
              <span className="ta-tabular font-medium">
                {formatDateVN(displayStart)} • {formatTimeVN(displayStart)} – {formatTimeVN(displayEnd)}
              </span>
            </div>
            {isRecurring && event.recurrenceRule && (
              <div className="flex items-center gap-2">
                <Repeat className="h-3.5 w-3.5 shrink-0" />
                <span>{formatRecurrenceSummaryVN(event.recurrenceRule)}</span>
              </div>
            )}
            <div className="flex items-center gap-2">
              <Users className="h-3.5 w-3.5 shrink-0" />
              <span>{event.groupName || 'Lịch cá nhân'}</span>
            </div>
            {event.location && (
              <div className="flex items-center gap-2">
                <MapPin className="h-3.5 w-3.5 shrink-0" />
                <span className="truncate">{event.location}</span>
              </div>
            )}
          </div>

          {event.description && (
            <p className="line-clamp-3 rounded-xl bg-bg px-3 py-2 text-xs leading-relaxed text-muted">
              {event.description}
            </p>
          )}

          {/* Join meeting primary button */}
          {meetingLink && event.status === 'SCHEDULED' && (
            <button
              type="button"
              onClick={() => openMeetingLinkExternal(meetingLink.url)}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-primary px-3.5 py-2 text-xs font-semibold text-white shadow-xs transition hover:bg-primary-hover"
            >
              <Video className="h-4 w-4" />
              Vào họp ngay · {meetingLink.label}
            </button>
          )}

          {/* 1-click RSVP for group events */}
          {isGroup && event.status === 'SCHEDULED' && (
            <div className="space-y-1.5 border-t border-border pt-2.5">
              <div className="text-[11px] font-medium text-muted">Phản hồi tham gia</div>
              <div className="grid grid-cols-3 gap-1.5">
                {(
                  [
                    ['ACCEPTED', 'Tham gia', Check, 'bg-emerald-600 text-white border-emerald-600'],
                    ['TENTATIVE', 'Có thể', HelpCircle, 'bg-amber-500 text-white border-amber-500'],
                    ['DECLINED', 'Từ chối', X, 'bg-rose-600 text-white border-rose-600'],
                  ] as const
                ).map(([value, label, Icon, activeClass]) => (
                  <button
                    key={value}
                    type="button"
                    disabled={busy}
                    onClick={() => void handleRsvp(value)}
                    className={`inline-flex items-center justify-center gap-1 rounded-lg border px-2 py-1.5 text-[11px] font-semibold transition ${
                      rsvp === value
                        ? activeClass
                        : 'border-border bg-bg text-fg hover:bg-surface-2'
                    }`}
                  >
                    <Icon className="h-3 w-3" />
                    {label}
                  </button>
                ))}
              </div>
            </div>
          )}

          {/* Live Alarm Roster Summary */}
          {isGroup && activeRoster.length > 0 && (
            <div className="space-y-1.5 border-t border-border pt-2.5">
              <div className="flex items-center justify-between text-[11px]">
                <span className="inline-flex items-center gap-1 font-medium text-fg">
                  <BellRing className="h-3 w-3 text-primary" /> Điểm danh báo thức
                </span>
                <span className="ta-tabular font-semibold text-emerald-600 dark:text-emerald-400">
                  {ackedCount}/{activeRoster.length} sẵn sàng
                </span>
              </div>
              <div className="max-h-28 space-y-1 overflow-y-auto">
                {activeRoster.slice(0, 5).map((r) => {
                  const canPingRow =
                    canPing &&
                    Number(r.userId) !== Number(user?.id) &&
                    (r.state === 'PENDING' || r.state === 'SNOOZED');
                  return (
                    <div
                      key={r.userId}
                      className="flex items-center justify-between gap-2 rounded-lg bg-bg px-2 py-1 text-[11px]"
                    >
                      <div className="flex min-w-0 items-center gap-1.5">
                        <UserAvatar
                          userId={r.userId}
                          avatarUrl={r.avatarUrl}
                          name={r.fullName}
                          size="xs"
                        />
                        <span className="truncate text-fg">{r.fullName}</span>
                      </div>
                      <div className="flex shrink-0 items-center gap-1.5">
                        {r.state === 'ACKED' ? (
                          <span className="inline-flex items-center gap-0.5 text-[10px] font-semibold text-emerald-600 dark:text-emerald-400">
                            <CheckCircle2 className="h-3 w-3" /> OK
                          </span>
                        ) : (
                          <span className="text-[10px] text-muted">
                            {r.state === 'SNOOZED' ? 'Snooze' : 'Chờ'}
                          </span>
                        )}
                        {canPingRow && (
                          <button
                            type="button"
                            disabled={pingingId === r.userId}
                            onClick={() => void handlePing(r.userId, r.fullName)}
                            className="inline-flex items-center gap-0.5 rounded bg-primary/10 px-1.5 py-0.5 text-[10px] font-semibold text-primary hover:bg-primary hover:text-white"
                          >
                            {pingingId === r.userId ? (
                              <Loader2 className="h-2.5 w-2.5 animate-spin" />
                            ) : (
                              <Send className="h-2.5 w-2.5" />
                            )}
                            Ping
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          )}

          {/* Bottom utility row */}
          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border pt-2.5">
            <div className="flex items-center gap-1.5">
              {event.status === 'SCHEDULED' && (
                <button
                  type="button"
                  onClick={() => {
                    startFocus({
                      durationMinutes: computeEventFocusMinutes(event, new Date()),
                      title: event.title,
                      linkedEventId: event.id,
                    });
                    onClose();
                  }}
                  className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-[11px] font-semibold text-fg transition hover:bg-surface-2"
                >
                  <Timer className="h-3 w-3 text-primary" />
                  Tập trung
                </button>
              )}
              <a
                href={`/api/calendar/events/${event.id}.ics`}
                download
                className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-[11px] font-semibold text-muted transition hover:bg-surface-2 hover:text-fg"
                title="Tải tệp .ics"
              >
                <Download className="h-3 w-3" />
                .ics
              </a>
            </div>

            <button
              type="button"
              onClick={() => {
                onClose();
                onEdit(event, occurrenceStart);
              }}
              className="rounded-lg px-2.5 py-1.5 text-[11px] font-semibold text-primary transition hover:bg-primary/10"
            >
              {editable ? 'Mở chỉnh sửa →' : 'Xem đầy đủ →'}
            </button>
          </div>
        </div>
      </div>

      <RecurrenceScopeModal
        open={scopePrompt != null}
        actionLabel={scopePrompt === 'delete' ? 'Xóa lịch' : 'Hủy lịch'}
        eventTitle={event.title}
        occurrenceStart={effectiveOcc}
        onCancel={() => setScopePrompt(null)}
        onConfirm={async (scope) => {
          const kind = scopePrompt;
          setScopePrompt(null);
          if (kind === 'delete') await executeDelete(scope);
          else await executeCancel(scope);
        }}
      />
    </div>
  );
}
