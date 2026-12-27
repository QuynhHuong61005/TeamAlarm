import { Bell, Plus, Repeat, Trash2 } from 'lucide-react';
import type {
  EventReminderSlot,
  RecurrenceConfig,
  ReminderChannel,
} from '../../../types/api';
import {
  DAY_TOKENS,
  DAY_TOKEN_LABELS,
  formatRecurrenceSummaryVN,
  buildRruleFromConfig,
} from '../../../lib/recurrence';

interface EventScheduleTabProps {
  editable: boolean;
  isExceptionRow: boolean;
  mailEnabled: boolean;
  recurrenceCfg: RecurrenceConfig;
  setRecurrenceCfg: (next: RecurrenceConfig) => void;
  reminders: EventReminderSlot[];
  setReminders: (next: EventReminderSlot[]) => void;
}

const REMINDER_PRESETS = [0, 5, 10, 15, 30, 60, 1440];

function formatPreset(min: number): string {
  if (min === 0) return 'Đúng giờ';
  if (min >= 1440) return `${min / 1440} ngày trước`;
  if (min >= 60) return `${min / 60} giờ trước`;
  return `${min} phút trước`;
}

export function EventScheduleTab({
  editable,
  isExceptionRow,
  mailEnabled,
  recurrenceCfg,
  setRecurrenceCfg,
  reminders,
  setReminders,
}: EventScheduleTabProps) {
  const rrulePreview = buildRruleFromConfig(recurrenceCfg);

  const toggleDay = (token: string) => {
    const exists = recurrenceCfg.byDays.includes(token);
    const nextDays = exists
      ? recurrenceCfg.byDays.filter((d) => d !== token)
      : [...recurrenceCfg.byDays, token];
    setRecurrenceCfg({ ...recurrenceCfg, byDays: nextDays });
  };

  const addReminder = () => {
    if (reminders.length >= 5) return;
    const nextMin = REMINDER_PRESETS.find((m) => !reminders.some((r) => r.remindBeforeMinutes === m)) ?? 30;
    setReminders([...reminders, { remindBeforeMinutes: nextMin, channel: 'WEBSOCKET' }]);
  };

  return (
    <div className="space-y-6">
      {/* Recurrence */}
      <section className="space-y-3 rounded-xl border border-border bg-bg/60 p-4">
        <div className="flex items-center justify-between gap-2">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
            <Repeat className="h-3.5 w-3.5 text-primary" /> Lặp lại sự kiện
          </h3>
          {rrulePreview && (
            <span className="rounded-md bg-primary/10 px-2 py-0.5 text-[11px] font-medium text-primary">
              {formatRecurrenceSummaryVN(rrulePreview)}
            </span>
          )}
        </div>

        {isExceptionRow ? (
          <p className="text-xs text-muted">
            Đây là một buổi ngoại lệ thuộc chuỗi lặp. Để thay đổi quy tắc lặp, hãy mở buổi gốc của chuỗi.
          </p>
        ) : (
          <>
            <div className="grid gap-3 sm:grid-cols-2">
              <div>
                <label className="mb-1 block text-xs font-medium text-muted">Tần suất</label>
                <select
                  disabled={!editable}
                  value={recurrenceCfg.freq}
                  onChange={(e) =>
                    setRecurrenceCfg({
                      ...recurrenceCfg,
                      freq: e.target.value as RecurrenceConfig['freq'],
                    })
                  }
                  className="w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-fg outline-none focus:border-primary disabled:opacity-65"
                >
                  <option value="NONE">Không lặp</option>
                  <option value="DAILY">Hàng ngày</option>
                  <option value="WEEKLY">Hàng tuần</option>
                  <option value="MONTHLY">Hàng tháng</option>
                  <option value="YEARLY">Hàng năm</option>
                </select>
              </div>

              {recurrenceCfg.freq !== 'NONE' && (
                <div>
                  <label className="mb-1 block text-xs font-medium text-muted">Mỗi (bước)</label>
                  <input
                    type="number"
                    min={1}
                    max={30}
                    disabled={!editable}
                    value={recurrenceCfg.interval}
                    onChange={(e) =>
                      setRecurrenceCfg({
                        ...recurrenceCfg,
                        interval: Math.max(1, Number(e.target.value) || 1),
                      })
                    }
                    className="ta-tabular w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-fg outline-none focus:border-primary disabled:opacity-65"
                  />
                </div>
              )}
            </div>

            {recurrenceCfg.freq === 'WEEKLY' && (
              <div>
                <label className="mb-1.5 block text-xs font-medium text-muted">Lặp vào thứ</label>
                <div className="flex flex-wrap gap-1.5">
                  {DAY_TOKENS.map((token) => {
                    const active = recurrenceCfg.byDays.includes(token);
                    return (
                      <button
                        key={token}
                        type="button"
                        disabled={!editable}
                        onClick={() => toggleDay(token)}
                        className={`rounded-lg border px-2.5 py-1 text-xs font-semibold transition ${
                          active
                            ? 'border-primary bg-primary text-white'
                            : 'border-border bg-surface text-muted hover:text-fg'
                        }`}
                      >
                        {DAY_TOKEN_LABELS[token]}
                      </button>
                    );
                  })}
                </div>
              </div>
            )}

            {recurrenceCfg.freq !== 'NONE' && (
              <div className="grid gap-3 sm:grid-cols-2">
                <div>
                  <label className="mb-1 block text-xs font-medium text-muted">Kết thúc lặp</label>
                  <select
                    disabled={!editable}
                    value={recurrenceCfg.endMode}
                    onChange={(e) =>
                      setRecurrenceCfg({
                        ...recurrenceCfg,
                        endMode: e.target.value as RecurrenceConfig['endMode'],
                      })
                    }
                    className="w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-fg outline-none focus:border-primary disabled:opacity-65"
                  >
                    <option value="NEVER">Không giới hạn</option>
                    <option value="COUNT">Sau số lần</option>
                    <option value="UNTIL">Đến ngày</option>
                  </select>
                </div>

                {recurrenceCfg.endMode === 'COUNT' && (
                  <div>
                    <label className="mb-1 block text-xs font-medium text-muted">Số buổi</label>
                    <input
                      type="number"
                      min={1}
                      max={365}
                      disabled={!editable}
                      value={recurrenceCfg.count}
                      onChange={(e) =>
                        setRecurrenceCfg({
                          ...recurrenceCfg,
                          count: Math.max(1, Number(e.target.value) || 1),
                        })
                      }
                      className="ta-tabular w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-fg outline-none focus:border-primary disabled:opacity-65"
                    />
                  </div>
                )}

                {recurrenceCfg.endMode === 'UNTIL' && (
                  <div>
                    <label className="mb-1 block text-xs font-medium text-muted">Ngày kết thúc</label>
                    <input
                      type="date"
                      disabled={!editable}
                      value={recurrenceCfg.untilDate}
                      onChange={(e) =>
                        setRecurrenceCfg({ ...recurrenceCfg, untilDate: e.target.value })
                      }
                      className="ta-tabular w-full rounded-xl border border-border bg-surface px-3 py-2 text-sm text-fg outline-none focus:border-primary disabled:opacity-65"
                    />
                  </div>
                )}
              </div>
            )}
          </>
        )}
      </section>

      {/* Reminders */}
      <section className="space-y-3 rounded-xl border border-border bg-bg/60 p-4">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
            <Bell className="h-3.5 w-3.5 text-primary" /> Mốc nhắc nhở ({reminders.length}/5)
          </h3>
          {editable && reminders.length < 5 && (
            <button
              type="button"
              onClick={addReminder}
              className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 text-xs font-semibold text-primary hover:bg-primary/10"
            >
              <Plus className="h-3.5 w-3.5" /> Thêm mốc
            </button>
          )}
        </div>

        {reminders.length === 0 ? (
          <p className="text-xs text-muted">Chưa có mốc nhắc nhở nào.</p>
        ) : (
          <div className="space-y-2">
            {reminders.map((r, idx) => (
              <div key={idx} className="flex flex-wrap items-center gap-2">
                <select
                  disabled={!editable}
                  value={r.remindBeforeMinutes}
                  onChange={(e) => {
                    const next = [...reminders];
                    next[idx] = { ...r, remindBeforeMinutes: Number(e.target.value) };
                    setReminders(next);
                  }}
                  className="flex-1 rounded-xl border border-border bg-surface px-3 py-2 text-xs text-fg outline-none focus:border-primary disabled:opacity-65"
                >
                  {REMINDER_PRESETS.map((min) => (
                    <option key={min} value={min}>
                      {formatPreset(min)}
                    </option>
                  ))}
                </select>

                <select
                  disabled={!editable}
                  value={r.channel}
                  onChange={(e) => {
                    const next = [...reminders];
                    next[idx] = { ...r, channel: e.target.value as ReminderChannel };
                    setReminders(next);
                  }}
                  className="rounded-xl border border-border bg-surface px-3 py-2 text-xs text-fg outline-none focus:border-primary disabled:opacity-65"
                >
                  <option value="WEBSOCKET">Báo thức Web</option>
                  {mailEnabled && <option value="EMAIL">Email</option>}
                  {mailEnabled && <option value="BOTH">Web + Email</option>}
                </select>

                {editable && (
                  <button
                    type="button"
                    onClick={() => setReminders(reminders.filter((_, i) => i !== idx))}
                    className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-danger/10 hover:text-danger"
                    aria-label="Xóa mốc nhắc"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                )}
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
