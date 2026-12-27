import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  CalendarCheck,
  ChevronLeft,
  ChevronRight,
  Clock,
  Loader2,
  Lock,
  Sparkles,
  Users,
  X,
} from 'lucide-react';
import type { BusyBlock, GroupFreeBusyResponse, SuggestedSlot } from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { getBrowserTimeZone } from '../../lib/aiDraftMapper';
import {
  addDays,
  formatDateVN,
  formatTimeVN,
  formatWeekdayShortVN,
  pad2,
  startOfDay,
  toIsoWithLocalOffset,
} from '../../lib/dateUtils';
import { UserAvatar } from '../common/UserAvatar';
import { snapMinutesTo15 } from '../../lib/calendarLayout';

interface FindFreeTimeModalProps {
  open: boolean;
  initialGroupId?: number | null;
  initialDate?: Date;
  initialDurationMinutes?: number;
  excludeEventId?: number | null;
  onClose: () => void;
  onApplySlot: (groupId: number, start: Date, end: Date) => void;
}

const WORK_START_HOUR = 7;
const WORK_END_HOUR = 21;
const TOTAL_MINUTES = (WORK_END_HOUR - WORK_START_HOUR) * 60;
const DURATION_OPTIONS = [30, 45, 60, 90, 120];
const HOUR_TICKS = Array.from({ length: WORK_END_HOUR - WORK_START_HOUR + 1 }, (_, i) => WORK_START_HOUR + i);

function toDateInputValue(d: Date): string {
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}

function fromDateInputValue(val: string): Date | null {
  const [y, m, d] = val.split('-').map(Number);
  if (!y || !m || !d) return null;
  return new Date(y, m - 1, d, 0, 0, 0, 0);
}

function blockOverlaps(aStartMs: number, aEndMs: number, b: BusyBlock): boolean {
  const bs = new Date(b.startTime).getTime();
  const be = new Date(b.endTime).getTime();
  return aStartMs < be && aEndMs > bs;
}

export function FindFreeTimeModal({
  open,
  initialGroupId,
  initialDate,
  initialDurationMinutes = 60,
  excludeEventId,
  onClose,
  onApplySlot,
}: FindFreeTimeModalProps) {
  const groups = useAppStore((s) => s.groups);
  const groupList = useMemo(() => Array.from(groups.values()), [groups]);

  const [selectedGroupId, setSelectedGroupId] = useState<number | null>(null);
  const [baseDate, setBaseDate] = useState<Date>(() => startOfDay(new Date()));
  const [daysCount, setDaysCount] = useState<1 | 3>(1);
  const [durationMinutes, setDurationMinutes] = useState<number>(60);
  const [includedUserIds, setIncludedUserIds] = useState<number[] | null>(null);

  const [data, setData] = useState<GroupFreeBusyResponse | null>(null);
  const [allMembersRoster, setAllMembersRoster] = useState<
    Array<{ userId: number; fullName: string; username: string; roleCode?: string | null }>
  >([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [selectedSlot, setSelectedSlot] = useState<{ start: Date; end: Date } | null>(null);

  // Initialize state when modal opens
  useEffect(() => {
    if (!open) return;
    const defaultGid =
      initialGroupId && groups.has(Number(initialGroupId))
        ? Number(initialGroupId)
        : groupList[0]?.id != null
          ? Number(groupList[0].id)
          : null;
    setSelectedGroupId(defaultGid);
    setBaseDate(startOfDay(initialDate || new Date()));
    setDurationMinutes(
      DURATION_OPTIONS.includes(initialDurationMinutes)
        ? initialDurationMinutes
        : Math.max(15, Math.min(480, Math.round(initialDurationMinutes || 60))),
    );
    setIncludedUserIds(null);
    setAllMembersRoster([]);
    setSelectedSlot(null);
    setError('');
  }, [open, initialGroupId, initialDate?.getTime(), initialDurationMinutes]);

  const fetchFreeBusy = useCallback(async () => {
    if (!open || !selectedGroupId) return;
    setLoading(true);
    setError('');
    try {
      const from = startOfDay(baseDate);
      const to = addDays(from, daysCount);
      const payload: Record<string, unknown> = {
        groupId: selectedGroupId,
        from: toIsoWithLocalOffset(from),
        to: toIsoWithLocalOffset(to),
        durationMinutes,
        workDayStartHour: WORK_START_HOUR,
        workDayEndHour: WORK_END_HOUR,
        timezone: getBrowserTimeZone(),
      };
      if (excludeEventId) {
        payload.excludeEventId = excludeEventId;
      }
      if (includedUserIds && includedUserIds.length > 0) {
        payload.userIds = includedUserIds;
      }

      const resp = await wsClient.request<GroupFreeBusyResponse>('GROUP_FREE_BUSY', payload);
      const result = resp.data;
      setData(result);

      if (!includedUserIds && Array.isArray(result.members)) {
        setAllMembersRoster(
          result.members.map((m) => ({
            userId: m.userId,
            fullName: m.fullName,
            username: m.username,
            roleCode: m.roleCode,
          })),
        );
      }

      if (result.suggestions && result.suggestions.length > 0) {
        setSelectedSlot((prev) => {
          if (
            prev &&
            prev.start.getTime() >= from.getTime() &&
            prev.end.getTime() <= to.getTime() &&
            Math.round((prev.end.getTime() - prev.start.getTime()) / 60_000) === durationMinutes
          ) {
            return prev;
          }
          const first = result.suggestions[0];
          return { start: new Date(first.startTime), end: new Date(first.endTime) };
        });
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải lịch trống của nhóm.');
    } finally {
      setLoading(false);
    }
  }, [open, selectedGroupId, baseDate, daysCount, durationMinutes, excludeEventId, includedUserIds]);

  useEffect(() => {
    void fetchFreeBusy();
  }, [fetchFreeBusy]);

  const days = useMemo(
    () => Array.from({ length: daysCount }, (_, i) => addDays(startOfDay(baseDate), i)),
    [baseDate, daysCount],
  );

  const selectedSlotStatus = useMemo(() => {
    if (!selectedSlot || !data?.members?.length) return null;
    const sMs = selectedSlot.start.getTime();
    const eMs = selectedSlot.end.getTime();
    let free = 0;
    let tentative = 0;
    let busy = 0;
    for (const m of data.members) {
      let hasHard = false;
      let hasTent = false;
      for (const b of m.blocks || []) {
        if (blockOverlaps(sMs, eMs, b)) {
          if (b.busyLevel === 'TENTATIVE') hasTent = true;
          else {
            hasHard = true;
            break;
          }
        }
      }
      if (hasHard) busy++;
      else if (hasTent) tentative++;
      else free++;
    }
    return { free, tentative, busy, total: data.members.length };
  }, [selectedSlot, data]);

  if (!open) return null;

  const toggleMember = (userId: number) => {
    const allIds = allMembersRoster.map((m) => m.userId);
    const current = includedUserIds ?? allIds;
    if (current.includes(userId)) {
      if (current.length <= 1) return; // Keep at least 1 member
      setIncludedUserIds(current.filter((id) => id !== userId));
    } else {
      const next = [...current, userId];
      setIncludedUserIds(next.length === allIds.length ? null : next);
    }
  };

  const handleTrackClick = (day: Date, clientX: number, rect: DOMRect) => {
    const ratio = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
    const offsetMin = snapMinutesTo15(ratio * TOTAL_MINUTES);
    const maxStartOffset = Math.max(0, TOTAL_MINUTES - durationMinutes);
    const clampedOffset = Math.max(0, Math.min(maxStartOffset, offsetMin));
    const start = new Date(
      day.getFullYear(),
      day.getMonth(),
      day.getDate(),
      WORK_START_HOUR,
      clampedOffset,
      0,
      0,
    );
    const end = new Date(start.getTime() + durationMinutes * 60_000);
    setSelectedSlot({ start, end });
  };

  const handleSelectSuggestion = (slot: SuggestedSlot) => {
    setSelectedSlot({
      start: new Date(slot.startTime),
      end: new Date(slot.endTime),
    });
  };

  const handleApply = () => {
    if (!selectedGroupId || !selectedSlot) return;
    onApplySlot(selectedGroupId, selectedSlot.start, selectedSlot.end);
    onClose();
  };

  return (
    <div className="fixed inset-0 z-[55] flex items-end justify-center p-0 sm:items-center sm:p-4">
      <div className="fixed inset-0 bg-black/50 backdrop-blur-[1px]" onClick={onClose} />
      <div
        role="dialog"
        aria-modal="true"
        className="ta-glass-strong animate-popover-in relative z-10 flex max-h-[92vh] w-full max-w-5xl flex-col overflow-hidden rounded-t-3xl sm:rounded-3xl"
      >
        {/* Header */}
        <div className="flex items-start justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-primary/10 text-primary">
              <Users className="h-4.5 w-4.5" />
            </span>
            <div>
              <h2 className="text-base font-semibold text-fg">Tìm giờ trống cho nhóm</h2>
              <p className="text-xs text-muted">
                Lịch cá nhân &amp; nhóm khác của thành viên được bảo mật (chỉ hiện “Bận”).
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Controls */}
        <div className="border-b border-border bg-bg/60 px-5 py-3 space-y-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <select
              value={selectedGroupId ?? ''}
              onChange={(e) => {
                const next = e.target.value ? Number(e.target.value) : null;
                setSelectedGroupId(next);
                setIncludedUserIds(null);
                setAllMembersRoster([]);
              }}
              className="rounded-lg border border-border bg-surface px-3 py-1.5 text-xs font-medium text-fg outline-none focus:border-primary"
            >
              {groupList.length === 0 && <option value="">Chưa có nhóm</option>}
              {groupList.map((g) => (
                <option key={g.id} value={g.id}>
                  Nhóm: {g.name}
                </option>
              ))}
            </select>

            <div className="flex items-center gap-1 rounded-lg border border-border bg-surface p-0.5">
              <button
                type="button"
                onClick={() => setBaseDate((d) => addDays(d, -daysCount))}
                className="flex h-7 w-7 items-center justify-center rounded-md text-muted hover:bg-surface-2 hover:text-fg"
                aria-label="Ngày trước"
              >
                <ChevronLeft className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={() => setBaseDate(startOfDay(new Date()))}
                className="rounded-md px-2 py-1 text-xs font-medium text-fg hover:bg-surface-2"
              >
                Hôm nay
              </button>
              <button
                type="button"
                onClick={() => setBaseDate((d) => addDays(d, daysCount))}
                className="flex h-7 w-7 items-center justify-center rounded-md text-muted hover:bg-surface-2 hover:text-fg"
                aria-label="Ngày sau"
              >
                <ChevronRight className="h-4 w-4" />
              </button>
            </div>

            <input
              type="date"
              value={toDateInputValue(baseDate)}
              onChange={(e) => {
                const parsed = fromDateInputValue(e.target.value);
                if (parsed) setBaseDate(parsed);
              }}
              className="rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-fg outline-none focus:border-primary"
            />

            <div className="flex items-center rounded-lg border border-border bg-surface p-0.5">
              {([1, 3] as const).map((n) => (
                <button
                  key={n}
                  type="button"
                  onClick={() => setDaysCount(n)}
                  className={`rounded-md px-2.5 py-1 text-xs font-medium transition ${
                    daysCount === n ? 'bg-primary text-white' : 'text-muted hover:text-fg'
                  }`}
                >
                  {n} ngày
                </button>
              ))}
            </div>

            <div className="flex items-center gap-1 rounded-lg border border-border bg-surface p-0.5">
              <Clock className="ml-1.5 h-3.5 w-3.5 text-muted" />
              {DURATION_OPTIONS.map((m) => (
                <button
                  key={m}
                  type="button"
                  onClick={() => {
                    setDurationMinutes(m);
                    setSelectedSlot((prev) =>
                      prev ? { start: prev.start, end: new Date(prev.start.getTime() + m * 60_000) } : null,
                    );
                  }}
                  className={`rounded-md px-2 py-1 text-xs font-medium transition ${
                    durationMinutes === m ? 'bg-primary text-white' : 'text-muted hover:text-fg'
                  }`}
                >
                  {m}p
                </button>
              ))}
            </div>
          </div>

          {allMembersRoster.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="mr-1 text-[11px] font-semibold text-muted">Thành viên:</span>
              {allMembersRoster.map((m) => {
                const active = !includedUserIds || includedUserIds.includes(m.userId);
                return (
                  <button
                    key={m.userId}
                    type="button"
                    onClick={() => toggleMember(m.userId)}
                    className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-[11px] font-medium transition ${
                      active
                        ? 'border-primary/40 bg-primary/10 text-primary'
                        : 'border-border bg-surface text-muted opacity-65 hover:opacity-100'
                    }`}
                  >
                    <span>{m.fullName}</span>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto px-5 py-4 space-y-4">
          {error && (
            <div className="rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2.5 text-xs text-danger">
              {error}
            </div>
          )}

          {!selectedGroupId ? (
            <div className="rounded-xl border border-dashed border-border py-12 text-center text-sm text-muted">
              Bạn cần tham gia hoặc tạo một nhóm trước khi sử dụng tính năng Tìm giờ trống.
            </div>
          ) : loading && !data ? (
            <div className="flex items-center justify-center py-12 text-sm text-muted">
              <Loader2 className="mr-2 h-4 w-4 animate-spin text-primary" />
              Đang quét lịch trống của nhóm...
            </div>
          ) : (
            <>
              {/* Suggested slots strip */}
              <div>
                <div className="mb-2 flex items-center gap-1.5 text-xs font-semibold text-fg">
                  <Sparkles className="h-3.5 w-3.5 text-primary" />
                  <span>Gợi ý khung giờ tốt nhất</span>
                  {loading && <Loader2 className="h-3 w-3 animate-spin text-muted" />}
                </div>
                {data && data.suggestions.length > 0 ? (
                  <div className="flex flex-wrap gap-2">
                    {data.suggestions.map((slot, idx) => {
                      const sMs = new Date(slot.startTime).getTime();
                      const isPicked =
                        selectedSlot != null && Math.abs(selectedSlot.start.getTime() - sMs) < 1000;
                      return (
                        <button
                          key={`${slot.startTime}-${idx}`}
                          type="button"
                          onClick={() => handleSelectSuggestion(slot)}
                          className={`flex flex-col items-start rounded-xl border px-3 py-2 text-left transition ${
                            isPicked
                              ? 'border-primary bg-primary/10 ring-1 ring-primary/40'
                              : slot.allFree
                                ? 'border-emerald-500/35 bg-emerald-500/8 hover:border-emerald-500/60'
                                : 'border-amber-500/35 bg-amber-500/8 hover:border-amber-500/60'
                          }`}
                        >
                          <div className="text-xs font-semibold text-fg">
                            {daysCount > 1 && (
                              <span className="mr-1 text-muted">
                                {formatWeekdayShortVN(new Date(slot.startTime))}{' '}
                                {new Date(slot.startTime).getDate()}/{new Date(slot.startTime).getMonth() + 1} •
                              </span>
                            )}
                            {formatTimeVN(slot.startTime)} – {formatTimeVN(slot.endTime)}
                          </div>
                          <div
                            className={`mt-0.5 text-[10px] font-medium ${
                              slot.allFree
                                ? 'text-emerald-700 dark:text-emerald-300'
                                : 'text-amber-700 dark:text-amber-300'
                            }`}
                          >
                            {slot.allFree
                              ? `Cả ${slot.totalMemberCount}/${slot.totalMemberCount} rảnh`
                              : slot.tentativeMemberCount > 0 && slot.freeMemberCount + slot.tentativeMemberCount === slot.totalMemberCount
                                ? `${slot.freeMemberCount} rảnh • ${slot.tentativeMemberCount} có thể`
                                : `${slot.freeMemberCount}/${slot.totalMemberCount} rảnh`}
                          </div>
                        </button>
                      );
                    })}
                  </div>
                ) : (
                  <p className="text-xs text-muted">
                    Không tìm thấy khung giờ rảnh trong khoảng này. Thử chuyển sang ngày khác hoặc xem 3 ngày.
                  </p>
                )}
              </div>

              {/* Legend */}
              <div className="flex flex-wrap items-center gap-4 text-[11px] text-muted">
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-4 rounded bg-primary/25 border border-primary/50" />
                  Lịch nhóm / của bạn
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span
                    className="h-3 w-4 rounded border border-rose-500/40"
                    style={{
                      backgroundImage:
                        'repeating-linear-gradient(-45deg, rgba(244,63,94,0.18), rgba(244,63,94,0.18) 3px, rgba(244,63,94,0.06) 3px, rgba(244,63,94,0.06) 6px)',
                    }}
                  />
                  Bận (riêng tư)
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-4 rounded border border-dashed border-amber-500/60 bg-amber-500/15" />
                  Có thể (TENTATIVE)
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-4 rounded border border-primary bg-primary/20" />
                  Khung giờ đang chọn (nhấn lên lưới để đổi)
                </span>
              </div>

              {/* Timeline grid per day */}
              <div className="space-y-4">
                {days.map((day) => {
                  const dayStart = new Date(
                    day.getFullYear(),
                    day.getMonth(),
                    day.getDate(),
                    WORK_START_HOUR,
                    0,
                    0,
                    0,
                  );
                  const dayEnd = new Date(
                    day.getFullYear(),
                    day.getMonth(),
                    day.getDate(),
                    WORK_END_HOUR,
                    0,
                    0,
                    0,
                  );
                  const dsMs = dayStart.getTime();
                  const deMs = dayEnd.getTime();

                  const hasSelectionOnDay =
                    selectedSlot != null &&
                    selectedSlot.start.getTime() < deMs &&
                    selectedSlot.end.getTime() > dsMs;
                  const selLeftPct = hasSelectionOnDay
                    ? Math.max(0, ((selectedSlot!.start.getTime() - dsMs) / (TOTAL_MINUTES * 60_000)) * 100)
                    : 0;
                  const selRightPct = hasSelectionOnDay
                    ? Math.min(100, ((selectedSlot!.end.getTime() - dsMs) / (TOTAL_MINUTES * 60_000)) * 100)
                    : 0;

                  return (
                    <div
                      key={day.toISOString()}
                      className="overflow-hidden rounded-xl border border-border bg-bg/40"
                    >
                      <div className="border-b border-border bg-surface-2/60 px-3 py-1.5 text-xs font-semibold text-fg">
                        {formatWeekdayShortVN(day)}, {formatDateVN(day)}
                      </div>

                      <div className="overflow-x-auto">
                        <div className="min-w-[680px]">
                          {/* Hour header */}
                          <div className="flex border-b border-border/70">
                            <div className="w-40 shrink-0 border-r border-border px-3 py-1 text-[10px] font-medium text-muted">
                              Thành viên ({data?.members?.length || 0})
                            </div>
                            <div className="relative flex-1 h-6">
                              {HOUR_TICKS.map((h, i) => {
                                const pct = (i / (HOUR_TICKS.length - 1)) * 100;
                                return (
                                  <span
                                    key={h}
                                    style={{ left: `${pct}%` }}
                                    className="absolute top-1 -translate-x-1/2 text-[10px] text-muted tabular-nums"
                                  >
                                    {pad2(h)}
                                  </span>
                                );
                              })}
                            </div>
                          </div>

                          {/* Member rows */}
                          {(data?.members || []).map((m) => (
                            <div
                              key={m.userId}
                              className="flex items-stretch border-b border-border/60 last:border-b-0"
                            >
                              <div className="flex w-40 shrink-0 items-center gap-2 border-r border-border bg-surface px-2.5 py-2">
                                <UserAvatar
                                  userId={m.userId}
                                  avatarUrl={m.avatarUrl}
                                  name={m.fullName || m.username}
                                  size="sm"
                                />
                                <div className="min-w-0">
                                  <div className="truncate text-xs font-medium text-fg">{m.fullName}</div>
                                  <div className="truncate text-[10px] text-muted">
                                    @{m.username}
                                  </div>
                                </div>
                              </div>

                              <div
                                onClick={(e) =>
                                  handleTrackClick(day, e.clientX, e.currentTarget.getBoundingClientRect())
                                }
                                className="relative flex-1 cursor-crosshair bg-surface/60"
                                title="Nhấn để chọn khung giờ bắt đầu tại đây"
                              >
                                {/* Vertical hour grid lines */}
                                {HOUR_TICKS.map((h, i) => (
                                  <div
                                    key={h}
                                    style={{ left: `${(i / (HOUR_TICKS.length - 1)) * 100}%` }}
                                    className="pointer-events-none absolute inset-y-0 border-l border-border/50"
                                  />
                                ))}

                                {/* Busy blocks */}
                                {(m.blocks || []).map((b, bi) => {
                                  const bs = new Date(b.startTime).getTime();
                                  const be = new Date(b.endTime).getTime();
                                  if (bs >= deMs || be <= dsMs) return null;
                                  const leftPct = Math.max(
                                    0,
                                    ((bs - dsMs) / (TOTAL_MINUTES * 60_000)) * 100,
                                  );
                                  const rightPct = Math.min(
                                    100,
                                    ((be - dsMs) / (TOTAL_MINUTES * 60_000)) * 100,
                                  );
                                  const widthPct = Math.max(1.5, rightPct - leftPct);
                                  const isTentative = b.busyLevel === 'TENTATIVE';

                                  return (
                                    <div
                                      key={bi}
                                      style={{
                                        left: `${leftPct}%`,
                                        width: `${widthPct}%`,
                                        ...(b.privateEvent && !isTentative
                                          ? {
                                              backgroundImage:
                                                'repeating-linear-gradient(-45deg, rgba(244,63,94,0.22), rgba(244,63,94,0.22) 4px, rgba(244,63,94,0.08) 4px, rgba(244,63,94,0.08) 8px)',
                                            }
                                          : {}),
                                      }}
                                      title={`${b.title} (${formatTimeVN(b.startTime)}–${formatTimeVN(b.endTime)})`}
                                      className={`pointer-events-none absolute bottom-1.5 top-1.5 flex items-center gap-0.5 overflow-hidden rounded-md px-1.5 text-[10px] font-medium ${
                                        isTentative
                                          ? 'border border-dashed border-amber-500/70 bg-amber-500/15 text-amber-800 dark:text-amber-200'
                                          : b.privateEvent
                                            ? 'border border-rose-500/40 text-rose-800 dark:text-rose-200'
                                            : 'border border-primary/45 bg-primary/20 text-primary'
                                      }`}
                                    >
                                      {b.privateEvent && <Lock className="h-2.5 w-2.5 shrink-0 opacity-75" />}
                                      <span className="truncate">{b.title}</span>
                                    </div>
                                  );
                                })}

                                {/* Candidate selection overlay */}
                                {hasSelectionOnDay && (
                                  <div
                                    style={{
                                      left: `${selLeftPct}%`,
                                      width: `${Math.max(1.5, selRightPct - selLeftPct)}%`,
                                    }}
                                    className="pointer-events-none absolute inset-y-0 border-x-2 border-primary bg-primary/15"
                                  />
                                )}
                              </div>
                            </div>
                          ))}
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            </>
          )}
        </div>

        {/* Footer */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border bg-surface px-5 py-3.5">
          <div className="text-xs">
            {selectedSlot && selectedSlotStatus ? (
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-semibold text-fg">
                  Đã chọn: {formatWeekdayShortVN(selectedSlot.start)} {formatDateVN(selectedSlot.start)} •{' '}
                  {formatTimeVN(selectedSlot.start)} – {formatTimeVN(selectedSlot.end)}
                </span>
                <span
                  className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                    selectedSlotStatus.busy === 0 && selectedSlotStatus.tentative === 0
                      ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                      : selectedSlotStatus.busy === 0
                        ? 'bg-amber-500/15 text-amber-700 dark:text-amber-300'
                        : 'bg-rose-500/15 text-rose-700 dark:text-rose-300'
                  }`}
                >
                  {selectedSlotStatus.free}/{selectedSlotStatus.total} rảnh
                  {selectedSlotStatus.tentative > 0 ? ` • ${selectedSlotStatus.tentative} có thể` : ''}
                  {selectedSlotStatus.busy > 0 ? ` • ${selectedSlotStatus.busy} bận` : ''}
                </span>
              </div>
            ) : (
              <span className="text-muted">Chọn một gợi ý hoặc nhấn lên lưới để chọn giờ.</span>
            )}
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              className="rounded-lg border border-border px-4 py-2 text-xs font-medium text-fg transition hover:bg-surface-2"
            >
              Đóng
            </button>
            <button
              type="button"
              disabled={!selectedGroupId || !selectedSlot}
              onClick={handleApply}
              className="inline-flex items-center gap-1.5 rounded-lg bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-50"
            >
              <CalendarCheck className="h-3.5 w-3.5" />
              Áp dụng khung giờ này
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
