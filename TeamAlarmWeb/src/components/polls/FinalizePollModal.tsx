import { type FormEvent, useEffect, useState } from 'react';
import { Bell, CalendarCheck, Clock, Loader2, Plus, Trash2, Video, X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { resolveMeetingLink } from '../../lib/meetingLink';
import { EVENT_COLORS } from '../../lib/permissions';
import { summarizeFinalizeRsvpPreview } from '../../lib/pollRanking';
import { formatDateVN, formatTimeVN, formatWeekdayShortVN } from '../../lib/dateUtils';
import type {
  CalendarEvent,
  EventReminderSlot,
  MeetingPoll,
  MeetingPollOption,
  ReminderChannel,
} from '../../types/api';

interface FinalizePollModalProps {
  poll: MeetingPoll | null;
  option: MeetingPollOption | null;
  onClose: () => void;
  onFinalized: (poll: MeetingPoll, event: CalendarEvent) => void;
}

const REMINDER_PRESETS = [0, 5, 10, 15, 30, 60, 1440];

function formatPreset(min: number): string {
  if (min === 0) return 'Đúng giờ';
  if (min >= 1440) return `${min / 1440} ngày trước`;
  if (min >= 60) return `${min / 60} giờ trước`;
  return `${min} phút trước`;
}

export function FinalizePollModal({
  poll,
  option,
  onClose,
  onFinalized,
}: FinalizePollModalProps) {
  const user = useAppStore((s) => s.user);
  const appConfig = useAppStore((s) => s.appConfig);
  const pushToast = useAppStore((s) => s.pushToast);

  const [title, setTitle] = useState('');
  const [location, setLocation] = useState('');
  const [meetingUrl, setMeetingUrl] = useState('');
  const [description, setDescription] = useState('');
  const [color, setColor] = useState('#2563EB');
  const [reminders, setReminders] = useState<EventReminderSlot[]>([
    { remindBeforeMinutes: 15, channel: 'WEBSOCKET' },
  ]);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!poll || !option) return;
    setTitle(poll.title);
    setLocation(poll.location || '');
    setMeetingUrl(poll.meetingUrl || '');
    setDescription(poll.description || '');
    setColor(poll.color || '#2563EB');
    setReminders([{ remindBeforeMinutes: 15, channel: 'WEBSOCKET' }]);
    setError('');
  }, [poll, option]);

  if (!poll || !option || !user) return null;

  const preview = summarizeFinalizeRsvpPreview(option, poll.totalMembers, user.id);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setError('');
    try {
      const resp = await wsClient.request<{ poll: MeetingPoll; event: CalendarEvent }>(
        'POLL_FINALIZE',
        {
          pollId: poll.id,
          optionId: option.id,
          title: title.trim() || poll.title,
          description: description.trim(),
          location: location.trim(),
          meetingUrl: meetingUrl.trim(),
          color,
          reminders,
        },
      );
      pushToast('Đã chốt thành sự kiện chính thức và tự cập nhật RSVP!', 'success');
      onFinalized(resp.data.poll, resp.data.event);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể chốt cuộc bình chọn.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-[65] flex items-end justify-center p-0 sm:items-center sm:p-4">
      <div className="fixed inset-0 bg-black/50 backdrop-blur-[1px]" onClick={onClose} />
      <form
        onSubmit={handleSubmit}
        role="dialog"
        aria-modal="true"
        className="ta-glass-strong animate-popover-in relative z-10 flex max-h-[90vh] w-full max-w-lg flex-col overflow-hidden rounded-t-3xl sm:rounded-3xl"
      >
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <CalendarCheck className="h-5 w-5 text-emerald-600 dark:text-emerald-400" />
            <h2 className="text-base font-semibold text-fg">Chốt thành sự kiện chính thức</h2>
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
            <div className="rounded-xl border border-danger/35 bg-danger/10 px-3.5 py-2.5 text-xs text-danger">
              {error}
            </div>
          )}

          <div className="rounded-xl border border-primary/25 bg-primary/8 p-3 text-xs">
            <div className="flex items-center gap-2 font-semibold text-fg">
              <Clock className="h-4 w-4 text-primary" />
              <span>
                {formatWeekdayShortVN(new Date(option.startTime))}, {formatDateVN(option.startTime)}{' '}
                • {formatTimeVN(option.startTime)} – {formatTimeVN(option.endTime)}
              </span>
            </div>
            <div className="mt-2 flex flex-wrap gap-1.5 text-[11px] font-semibold">
              <span className="rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-emerald-700 dark:text-emerald-300">
                Tham gia (ACCEPTED): {preview.accepted}
              </span>
              <span className="rounded-full bg-amber-500/15 px-2.5 py-0.5 text-amber-800 dark:text-amber-300">
                Có thể (TENTATIVE): {preview.tentative}
              </span>
              <span className="rounded-full bg-rose-500/15 px-2.5 py-0.5 text-rose-700 dark:text-rose-300">
                Từ chối (DECLINED): {preview.declined}
              </span>
              <span className="rounded-full bg-slate-500/15 px-2.5 py-0.5 text-slate-600 dark:text-slate-300">
                Chờ phản hồi (PENDING): {preview.pending}
              </span>
            </div>
          </div>

          <div className="space-y-3">
            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Tiêu đề sự kiện</label>
              <input
                type="text"
                maxLength={150}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Địa điểm</label>
              <input
                type="text"
                maxLength={150}
                value={location}
                onChange={(e) => setLocation(e.target.value)}
                placeholder="Google Meet / Phòng học"
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
              />
            </div>

            <div>
              <div className="mb-1 flex items-center justify-between gap-2">
                <label className="flex items-center gap-1.5 text-xs font-semibold text-muted">
                  <Video className="h-3.5 w-3.5" /> Link họp trực tuyến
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
              <label className="mb-1 block text-xs font-semibold text-muted">Mô tả</label>
              <textarea
                rows={2}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none focus:border-primary"
              />
            </div>

            <div>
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

            <div>
              <div className="mb-1.5 flex items-center justify-between">
                <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-muted">
                  <Bell className="h-3.5 w-3.5 text-primary" /> Nhắc nhở báo thức
                </span>
                <button
                  type="button"
                  onClick={() =>
                    setReminders((prev) => [
                      ...prev,
                      { remindBeforeMinutes: 5, channel: 'WEBSOCKET' },
                    ])
                  }
                  className="inline-flex items-center gap-1 text-[11px] font-semibold text-primary hover:underline"
                >
                  <Plus className="h-3 w-3" /> Thêm mốc nhắc
                </button>
              </div>
              {reminders.length === 0 ? (
                <p className="text-[11px] text-muted">Không đặt nhắc nhở.</p>
              ) : (
                <div className="space-y-1.5">
                  {reminders.map((r, idx) => (
                    <div key={idx} className="flex items-center gap-2">
                      <select
                        value={r.remindBeforeMinutes}
                        onChange={(e) => {
                          const next = [...reminders];
                          next[idx] = { ...next[idx], remindBeforeMinutes: Number(e.target.value) };
                          setReminders(next);
                        }}
                        className="flex-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary"
                      >
                        {REMINDER_PRESETS.map((m) => (
                          <option key={m} value={m}>
                            {formatPreset(m)}
                          </option>
                        ))}
                      </select>
                      <select
                        value={r.channel}
                        onChange={(e) => {
                          const next = [...reminders];
                          next[idx] = { ...next[idx], channel: e.target.value as ReminderChannel };
                          setReminders(next);
                        }}
                        className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary"
                      >
                        <option value="WEBSOCKET">Thông báo Web</option>
                        {appConfig.mailEnabled && <option value="EMAIL">Email</option>}
                        {appConfig.mailEnabled && <option value="BOTH">Web + Email</option>}
                      </select>
                      <button
                        type="button"
                        onClick={() => setReminders((prev) => prev.filter((_, i) => i !== idx))}
                        className="flex h-7 w-7 items-center justify-center rounded-lg text-muted hover:bg-danger/10 hover:text-danger"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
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
            disabled={saving}
            className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-4 py-2 text-xs font-semibold text-white transition hover:bg-emerald-700 disabled:opacity-60"
          >
            {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            Chốt lịch &amp; Gửi cả nhóm
          </button>
        </div>
      </form>
    </div>
  );
}
