import { type FormEvent, useEffect, useMemo, useRef, useState } from 'react';
import {
  CalendarPlus,
  Check,
  Clock,
  Loader2,
  MapPin,
  Plus,
  Sparkles,
  Trash2,
  Video,
  X,
} from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { resolveMeetingLink } from '../../lib/meetingLink';
import { canCreateInGroup, EVENT_COLORS } from '../../lib/permissions';
import { getBrowserTimeZone } from '../../lib/aiDraftMapper';
import {
  addDays,
  formatDateVN,
  formatTimeVN,
  formatWeekdayShortVN,
  fromLocalInputToIsoOffset,
  pad2,
  startOfDay,
  toIsoWithLocalOffset,
  toLocalInputValue,
} from '../../lib/dateUtils';
import type { GroupFreeBusyResponse, MeetingPoll, SuggestedSlot } from '../../types/api';

interface CreatePollModalProps {
  open: boolean;
  defaultGroupId?: number | null;
  onClose: () => void;
  onCreated: (poll: MeetingPoll) => void;
}

interface CandidateSlot {
  key: string;
  startIso: string;
  endIso: string;
}

const DURATION_OPTIONS = [30, 45, 60, 90, 120];

export function CreatePollModal({
  open,
  defaultGroupId,
  onClose,
  onCreated,
}: CreatePollModalProps) {
  const groups = useAppStore((s) => s.groups);
  const pushToast = useAppStore((s) => s.pushToast);

  const creatableGroups = useMemo(
    () => Array.from(groups.values()).filter((g) => canCreateInGroup(g)),
    [groups],
  );

  const [groupId, setGroupId] = useState<string>('');
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [location, setLocation] = useState('');
  const [meetingUrl, setMeetingUrl] = useState('');
  const [color, setColor] = useState('#2563EB');
  const [durationMinutes, setDurationMinutes] = useState<number>(60);
  const [deadlineLocal, setDeadlineLocal] = useState('');
  const [options, setOptions] = useState<CandidateSlot[]>([]);

  const [manualStartLocal, setManualStartLocal] = useState('');
  const [suggestDate, setSuggestDate] = useState('');
  const [suggestDays, setSuggestDays] = useState<1 | 3>(3);
  const [suggestLoading, setSuggestLoading] = useState(false);
  const [suggestions, setSuggestions] = useState<SuggestedSlot[]>([]);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const wasOpenRef = useRef(false);

  useEffect(() => {
    const justOpened = open && !wasOpenRef.current;
    wasOpenRef.current = open;
    if (!justOpened) return;
    const pickedGroup =
      defaultGroupId && creatableGroups.some((g) => Number(g.id) === Number(defaultGroupId))
        ? String(defaultGroupId)
        : creatableGroups[0]
          ? String(creatableGroups[0].id)
          : '';
    const tomorrow = addDays(startOfDay(new Date()), 1);
    const tomorrow9 = new Date(
      tomorrow.getFullYear(),
      tomorrow.getMonth(),
      tomorrow.getDate(),
      9,
      0,
      0,
      0,
    );
    setGroupId(pickedGroup);
    setTitle('');
    setDescription('');
    setLocation('');
    setMeetingUrl('');
    setColor('#2563EB');
    setDurationMinutes(60);
    setDeadlineLocal('');
    setOptions([]);
    setManualStartLocal(toLocalInputValue(tomorrow9));
    setSuggestDate(
      `${tomorrow.getFullYear()}-${pad2(tomorrow.getMonth() + 1)}-${pad2(tomorrow.getDate())}`,
    );
    setSuggestions([]);
    setError('');
  }, [open, defaultGroupId, creatableGroups]);

  // If the selected group disappears while modal is open, pick the next available group without wiping inputs
  useEffect(() => {
    if (!open || !groupId) return;
    if (!creatableGroups.some((g) => String(g.id) === groupId)) {
      setGroupId(creatableGroups[0] ? String(creatableGroups[0].id) : '');
    }
  }, [open, groupId, creatableGroups]);

  if (!open) return null;

  const makeSlotKey = (startIso: string, endIso: string) =>
    `${new Date(startIso).getTime()}:${new Date(endIso).getTime()}`;

  const addSlot = (startIso: string, endIso: string) => {
    const key = makeSlotKey(startIso, endIso);
    if (options.some((o) => o.key === key)) return false;
    if (options.length >= 20) {
      setError('Tối đa 20 khung giờ ứng viên.');
      return false;
    }
    setOptions((prev) =>
      [...prev, { key, startIso, endIso }].sort(
        (a, b) => new Date(a.startIso).getTime() - new Date(b.startIso).getTime(),
      ),
    );
    setError('');
    return true;
  };

  const handleAddManualSlot = () => {
    const startIso = fromLocalInputToIsoOffset(manualStartLocal);
    if (!startIso) {
      setError('Vui lòng chọn thời gian bắt đầu hợp lệ.');
      return;
    }
    const endDate = new Date(new Date(startIso).getTime() + durationMinutes * 60_000);
    const endIso = toIsoWithLocalOffset(endDate);
    if (!addSlot(startIso, endIso)) {
      setError('Khung giờ này đã có trong danh sách.');
    }
  };

  const handleFetchSuggestions = async () => {
    if (!groupId) {
      setError('Vui lòng chọn nhóm trước khi gợi ý giờ rảnh.');
      return;
    }
    const [y, m, d] = suggestDate.split('-').map(Number);
    if (!y || !m || !d) return;
    setSuggestLoading(true);
    setError('');
    try {
      const from = new Date(y, m - 1, d, 0, 0, 0, 0);
      const to = addDays(from, suggestDays);
      const resp = await wsClient.request<GroupFreeBusyResponse>('GROUP_FREE_BUSY', {
        groupId: Number(groupId),
        from: toIsoWithLocalOffset(from),
        to: toIsoWithLocalOffset(to),
        durationMinutes,
        workDayStartHour: 7,
        workDayEndHour: 21,
        timezone: getBrowserTimeZone(),
      });
      setSuggestions(resp.data?.suggestions || []);
      if (!resp.data?.suggestions?.length) {
        pushToast('Không tìm thấy khung giờ gợi ý trong khoảng ngày này.', 'info');
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể lấy gợi ý giờ trống.');
    } finally {
      setSuggestLoading(false);
    }
  };

  const toggleSuggestedSlot = (slot: SuggestedSlot) => {
    const key = makeSlotKey(slot.startTime, slot.endTime);
    if (options.some((o) => o.key === key)) {
      setOptions((prev) => prev.filter((o) => o.key !== key));
    } else {
      addSlot(slot.startTime, slot.endTime);
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError('');
    if (!groupId) {
      setError('Bạn cần chọn một nhóm có quyền tạo lịch.');
      return;
    }
    if (!title.trim()) {
      setError('Tiêu đề cuộc bình chọn không được để trống.');
      return;
    }
    if (options.length < 2) {
      setError('Cần thêm ít nhất 2 khung giờ ứng viên để bình chọn.');
      return;
    }
    const deadlineIso = deadlineLocal ? fromLocalInputToIsoOffset(deadlineLocal) : null;
    setSaving(true);
    try {
      const resp = await wsClient.request<{ poll: MeetingPoll }>('POLL_CREATE', {
        groupId: Number(groupId),
        title: title.trim(),
        description: description.trim() || null,
        location: location.trim() || null,
        meetingUrl: meetingUrl.trim() || null,
        color,
        durationMinutes,
        deadlineAt: deadlineIso,
        options: options.map((o) => ({ startTime: o.startIso, endTime: o.endIso })),
      });
      pushToast('Đã tạo cuộc bình chọn giờ họp!', 'success');
      onCreated(resp.data.poll);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tạo cuộc bình chọn.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-[60] flex items-end justify-center p-0 sm:items-center sm:p-4">
      <div className="fixed inset-0 bg-black/50 backdrop-blur-[1px]" onClick={onClose} />
      <form
        onSubmit={handleSubmit}
        role="dialog"
        aria-modal="true"
        className="ta-glass-strong animate-popover-in relative z-10 flex max-h-[92vh] w-full max-w-2xl flex-col overflow-hidden rounded-t-3xl sm:rounded-3xl"
      >
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <CalendarPlus className="h-5 w-5 text-primary" />
            <h2 className="text-base font-semibold text-fg">Tạo bình chọn giờ họp nhóm</h2>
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

        <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4">
          {error && (
            <div className="rounded-xl border border-danger/35 bg-danger/10 px-3.5 py-2.5 text-xs font-medium text-danger">
              {error}
            </div>
          )}

          {creatableGroups.length === 0 ? (
            <div className="rounded-xl border border-dashed border-border p-6 text-center text-sm text-muted">
              Bạn cần vai trò EDITOR, ADMIN hoặc OWNER trong ít nhất 1 nhóm để tạo bình chọn giờ họp.
            </div>
          ) : (
            <>
              <div className="grid gap-3 sm:grid-cols-2">
                <div className="sm:col-span-2">
                  <label className="mb-1 block text-xs font-semibold text-muted">Tiêu đề *</label>
                  <input
                    type="text"
                    maxLength={150}
                    value={title}
                    onChange={(e) => setTitle(e.target.value)}
                    placeholder="VD: Họp chốt giao diện & báo cáo tuần 8"
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  />
                </div>

                <div>
                  <label className="mb-1 block text-xs font-semibold text-muted">Nhóm *</label>
                  <select
                    value={groupId}
                    onChange={(e) => {
                      setGroupId(e.target.value);
                      setSuggestions([]);
                    }}
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  >
                    {creatableGroups.map((g) => (
                      <option key={g.id} value={g.id}>
                        {g.name} ({g.currentUserRole})
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label className="mb-1 block text-xs font-semibold text-muted">Thời lượng</label>
                  <select
                    value={durationMinutes}
                    onChange={(e) => {
                      const nextDur = Number(e.target.value);
                      setDurationMinutes(nextDur);
                      setOptions((prev) => {
                        const seen = new Set<string>();
                        const updated: CandidateSlot[] = [];
                        for (const o of prev) {
                          const endIso = toIsoWithLocalOffset(
                            new Date(new Date(o.startIso).getTime() + nextDur * 60_000),
                          );
                          const key = makeSlotKey(o.startIso, endIso);
                          if (!seen.has(key)) {
                            seen.add(key);
                            updated.push({ key, startIso: o.startIso, endIso });
                          }
                        }
                        return updated;
                      });
                    }}
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  >
                    {DURATION_OPTIONS.map((m) => (
                      <option key={m} value={m}>
                        {m} phút
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label className="mb-1 block text-xs font-semibold text-muted">
                    Địa điểm
                  </label>
                  <div className="relative">
                    <MapPin className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-muted" />
                    <input
                      type="text"
                      maxLength={150}
                      value={location}
                      onChange={(e) => setLocation(e.target.value)}
                      placeholder="Phòng B204 / Online"
                      className="w-full rounded-xl border border-border bg-bg py-2 pl-9 pr-3 text-sm text-fg outline-none focus:border-primary"
                    />
                  </div>
                </div>

                <div className="sm:col-span-2">
                  <div className="mb-1 flex items-center justify-between gap-2">
                    <label className="flex items-center gap-1.5 text-xs font-semibold text-muted">
                      <Video className="h-3.5 w-3.5" /> Link họp trực tuyến (tùy chọn)
                    </label>
                    {(() => {
                      const detected = resolveMeetingLink(meetingUrl, null);
                      return detected ? (
                        <span className="rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-semibold text-primary">
                          {detected.label}
                        </span>
                      ) : null;
                    })()}
                  </div>
                  <input
                    type="url"
                    value={meetingUrl}
                    onChange={(e) => setMeetingUrl(e.target.value)}
                    placeholder="https://meet.google.com/... hoặc https://zoom.us/j/..."
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  />
                </div>

                <div>
                  <label className="mb-1 block text-xs font-semibold text-muted">
                    Hạn chót bỏ phiếu (tùy chọn)
                  </label>
                  <input
                    type="datetime-local"
                    value={deadlineLocal}
                    onChange={(e) => setDeadlineLocal(e.target.value)}
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  />
                </div>

                <div className="sm:col-span-2">
                  <label className="mb-1 block text-xs font-semibold text-muted">Mô tả</label>
                  <textarea
                    rows={2}
                    value={description}
                    onChange={(e) => setDescription(e.target.value)}
                    placeholder="Nội dung chính sẽ thảo luận..."
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
                  />
                </div>

                <div className="sm:col-span-2">
                  <label className="mb-1 block text-xs font-semibold text-muted">Màu sự kiện</label>
                  <div className="flex flex-wrap gap-2">
                    {EVENT_COLORS.map((c) => (
                      <button
                        key={c}
                        type="button"
                        onClick={() => setColor(c)}
                        title={c}
                        className={`h-7 w-7 rounded-full border-2 transition ${
                          color === c ? 'scale-110 border-fg' : 'border-transparent'
                        }`}
                        style={{ backgroundColor: c }}
                      />
                    ))}
                  </div>
                </div>
              </div>

              {/* Free/Busy smart suggestions */}
              <div className="space-y-2.5 rounded-xl border border-primary/25 bg-primary/5 p-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-primary">
                    <Sparkles className="h-3.5 w-3.5" />
                    Tự gợi ý khung giờ rảnh của nhóm
                  </span>
                  <div className="flex items-center gap-2">
                    <input
                      type="date"
                      value={suggestDate}
                      onChange={(e) => setSuggestDate(e.target.value)}
                      className="rounded-lg border border-border bg-surface px-2 py-1 text-xs text-fg outline-none focus:border-primary"
                    />
                    <select
                      value={suggestDays}
                      onChange={(e) => setSuggestDays(Number(e.target.value) as 1 | 3)}
                      className="rounded-lg border border-border bg-surface px-2 py-1 text-xs text-fg outline-none focus:border-primary"
                    >
                      <option value={1}>1 ngày</option>
                      <option value={3}>3 ngày</option>
                    </select>
                    <button
                      type="button"
                      disabled={suggestLoading || !groupId}
                      onClick={handleFetchSuggestions}
                      className="inline-flex items-center gap-1 rounded-lg bg-primary px-2.5 py-1 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
                    >
                      {suggestLoading ? (
                        <Loader2 className="h-3 w-3 animate-spin" />
                      ) : (
                        <Sparkles className="h-3 w-3" />
                      )}
                      Gợi ý
                    </button>
                  </div>
                </div>

                {suggestions.length > 0 && (
                  <div className="flex flex-wrap gap-1.5">
                    {suggestions.map((s, idx) => {
                      const key = makeSlotKey(s.startTime, s.endTime);
                      const picked = options.some((o) => o.key === key);
                      return (
                        <button
                          key={`${s.startTime}-${idx}`}
                          type="button"
                          onClick={() => toggleSuggestedSlot(s)}
                          className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-left text-[11px] font-medium transition ${
                            picked
                              ? 'border-primary bg-primary text-white'
                              : 'border-border bg-surface text-fg hover:border-primary/50'
                          }`}
                        >
                          {picked && <Check className="h-3 w-3 shrink-0" />}
                          <span>
                            {formatWeekdayShortVN(new Date(s.startTime))}{' '}
                            {formatDateVN(s.startTime)} • {formatTimeVN(s.startTime)}–
                            {formatTimeVN(s.endTime)}
                          </span>
                          <span className={picked ? 'text-white/85' : 'text-emerald-600 dark:text-emerald-400'}>
                            ({s.freeMemberCount}/{s.totalMemberCount})
                          </span>
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>

              {/* Manual slot adder */}
              <div className="space-y-2">
                <label className="block text-xs font-semibold text-muted">
                  Thêm khung giờ thủ công (từ 2 đến 20 lựa chọn)
                </label>
                <div className="flex flex-wrap items-center gap-2">
                  <input
                    type="datetime-local"
                    value={manualStartLocal}
                    onChange={(e) => setManualStartLocal(e.target.value)}
                    className="flex-1 rounded-xl border border-border bg-bg px-3 py-2 text-xs text-fg outline-none focus:border-primary"
                  />
                  <button
                    type="button"
                    onClick={handleAddManualSlot}
                    className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface-2 px-3 py-2 text-xs font-semibold text-fg transition hover:border-primary/50"
                  >
                    <Plus className="h-3.5 w-3.5" />
                    Thêm ({durationMinutes}p)
                  </button>
                </div>
              </div>

              {/* Selected options list */}
              <div className="space-y-1.5">
                <div className="text-xs font-semibold text-muted">
                  Các khung giờ ứng viên ({options.length}/20)
                </div>
                {options.length === 0 ? (
                  <div className="rounded-xl border border-dashed border-border py-5 text-center text-xs text-muted">
                    Chưa có khung giờ nào. Hãy bấm “Gợi ý” hoặc thêm thủ công ở trên.
                  </div>
                ) : (
                  <div className="space-y-1.5">
                    {options.map((o) => (
                      <div
                        key={o.key}
                        className="flex items-center justify-between rounded-xl border border-border bg-bg px-3 py-2 text-xs"
                      >
                        <span className="inline-flex items-center gap-2 font-medium text-fg">
                          <Clock className="h-3.5 w-3.5 text-primary" />
                          {formatWeekdayShortVN(new Date(o.startIso))}, {formatDateVN(o.startIso)} •{' '}
                          {formatTimeVN(o.startIso)} – {formatTimeVN(o.endIso)}
                        </span>
                        <button
                          type="button"
                          onClick={() => setOptions((prev) => prev.filter((x) => x.key !== o.key))}
                          className="rounded-lg p-1 text-muted hover:bg-danger/10 hover:text-danger"
                          aria-label="Xóa khung giờ"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </>
          )}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-border bg-surface px-5 py-3.5">
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg border border-border px-4 py-2 text-xs font-medium text-fg transition hover:bg-surface-2"
          >
            Hủy
          </button>
          <button
            type="submit"
            disabled={saving || creatableGroups.length === 0}
            className="inline-flex items-center gap-1.5 rounded-lg bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
          >
            {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            Tạo cuộc bình chọn
          </button>
        </div>
      </form>
    </div>
  );
}
