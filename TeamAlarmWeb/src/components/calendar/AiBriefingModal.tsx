import { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, CalendarClock, CheckSquare, Loader2, RefreshCw, Sparkles, X } from 'lucide-react';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import { getBrowserTimeZone } from '../../lib/aiDraftMapper';
import { formatDateTimeVN } from '../../lib/dateUtils';
import type { AiBriefingResponse } from '../../types/api';

interface AiBriefingModalProps {
  open: boolean;
  onClose: () => void;
  onOpenEvent: (eventId: number, occurrenceStart?: string) => void;
  onOpenTask?: (taskId: number) => void;
}

export function AiBriefingModal({ open, onClose, onOpenEvent, onOpenTask }: AiBriefingModalProps) {
  const [range, setRange] = useState<'TODAY' | 'WEEK'>('TODAY');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [data, setData] = useState<AiBriefingResponse | null>(null);

  const loadBriefing = useCallback(async (targetRange: 'TODAY' | 'WEEK') => {
    setLoading(true);
    setError('');
    try {
      const res = await apiClient.getAiBriefing({
        range: targetRange,
        timezone: getBrowserTimeZone(),
      });
      setData(res);
    } catch (err) {
      setError(err instanceof ApiRequestError ? err.message : 'Không thể tổng hợp lịch trình.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (open) {
      void loadBriefing(range);
    }
  }, [open, range, loadBriefing]);

  if (!open) return null;

  const meetingHours = data ? (data.stats.totalMeetingMinutes / 60).toFixed(1) : '0.0';

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4 backdrop-blur-xs">
      <div className="ta-glass-strong animate-popover-in flex max-h-[88vh] w-full max-w-2xl flex-col rounded-3xl">
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <Sparkles className="h-5 w-5 text-primary" />
            <h2 className="text-base font-semibold">Tóm tắt lịch trình</h2>
            {data && (
              <span
                className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                  data.source === 'GEMINI'
                    ? 'bg-primary/15 text-primary'
                    : 'bg-surface-2 text-muted'
                }`}
              >
                {data.source === 'GEMINI' ? 'Gemini AI' : 'Phân tích nhanh'}
              </span>
            )}
          </div>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              disabled={loading}
              onClick={() => void loadBriefing(range)}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
              title="Làm mới"
            >
              <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
            </button>
            <button
              type="button"
              onClick={onClose}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        <div className="flex items-center gap-2 border-b border-border px-5 py-3">
          {(['TODAY', 'WEEK'] as const).map((r) => (
            <button
              key={r}
              type="button"
              onClick={() => setRange(r)}
              className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                range === r ? 'bg-primary text-white' : 'bg-bg text-muted hover:text-fg'
              }`}
            >
              {r === 'TODAY' ? 'Hôm nay' : '7 ngày tới'}
            </button>
          ))}
        </div>

        <div className="flex-1 overflow-y-auto p-5">
          {loading && !data ? (
            <div className="flex flex-col items-center py-12 text-muted">
              <Loader2 className="h-6 w-6 animate-spin text-primary" />
              <p className="mt-2 text-sm">Đang tổng hợp lịch họp &amp; công việc...</p>
            </div>
          ) : error ? (
            <div className="rounded-xl border border-danger/30 bg-danger/10 p-4 text-sm text-danger">
              {error}
            </div>
          ) : data ? (
            <div className="space-y-5">
              <div>
                <h3 className="text-lg font-bold text-fg">{data.headline}</h3>
                <p className="mt-1 text-sm leading-relaxed text-muted">{data.summary}</p>
              </div>

              <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
                <div className="rounded-xl border border-border bg-bg p-3">
                  <div className="text-[11px] text-muted">Sự kiện</div>
                  <div className="mt-0.5 text-lg font-bold">{data.stats.eventCount}</div>
                  <div className="text-[11px] text-muted">{meetingHours} giờ họp</div>
                </div>
                <div className="rounded-xl border border-border bg-bg p-3">
                  <div className="text-[11px] text-muted">Trùng lịch</div>
                  <div className={`mt-0.5 text-lg font-bold ${data.stats.conflictCount > 0 ? 'text-danger' : 'text-emerald-600'}`}>
                    {data.stats.conflictCount}
                  </div>
                  <div className="text-[11px] text-muted">cặp xung đột</div>
                </div>
                <div className="rounded-xl border border-border bg-bg p-3">
                  <div className="text-[11px] text-muted">Quá hạn</div>
                  <div className={`mt-0.5 text-lg font-bold ${data.stats.overdueTaskCount > 0 ? 'text-danger' : 'text-emerald-600'}`}>
                    {data.stats.overdueTaskCount}
                  </div>
                  <div className="text-[11px] text-muted">công việc</div>
                </div>
                <div className="rounded-xl border border-border bg-bg p-3">
                  <div className="text-[11px] text-muted">Sắp đến hạn</div>
                  <div className="mt-0.5 text-lg font-bold text-primary">{data.stats.dueTaskCount}</div>
                  <div className="text-[11px] text-muted">công việc</div>
                </div>
              </div>

              {data.warnings.length > 0 && (
                <div className="space-y-1 rounded-xl border border-warning/40 bg-amber-500/10 p-3 text-xs text-amber-900 dark:text-amber-200">
                  {data.warnings.map((w, i) => (
                    <div key={i} className="flex items-start gap-2">
                      <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
                      <span>{w}</span>
                    </div>
                  ))}
                </div>
              )}

              {data.topPriorities.length > 0 && (
                <div>
                  <h4 className="mb-2 text-xs font-semibold uppercase tracking-wider text-muted">
                    Ưu tiên hàng đầu
                  </h4>
                  <ul className="space-y-1.5 text-sm">
                    {data.topPriorities.map((p, i) => (
                      <li key={i} className="flex items-start gap-2 rounded-lg bg-bg px-3 py-2">
                        <span className="mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-primary/15 text-[11px] font-bold text-primary">
                          {i + 1}
                        </span>
                        <span>{p}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <div>
                  <h4 className="mb-2 flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
                    <CalendarClock className="h-3.5 w-3.5" /> Cuộc họp sắp tới
                  </h4>
                  {data.stats.upcomingEvents.length === 0 ? (
                    <p className="text-xs text-muted">Không có lịch nào.</p>
                  ) : (
                    <div className="space-y-1.5">
                      {data.stats.upcomingEvents.map((ev) => (
                        <button
                          key={`${ev.id}-${ev.startTime}`}
                          type="button"
                          onClick={() => {
                            onClose();
                            onOpenEvent(ev.id, ev.startTime);
                          }}
                          className="w-full rounded-lg border border-border bg-bg px-3 py-2 text-left text-xs transition hover:border-primary"
                        >
                          <div className="flex items-center justify-between gap-2 font-semibold">
                            <span className="truncate">{ev.title}</span>
                            {ev.conflict && (
                              <span className="shrink-0 rounded bg-danger/15 px-1.5 py-0.5 text-[10px] text-danger">
                                Trùng
                              </span>
                            )}
                          </div>
                          <div className="mt-0.5 text-[11px] text-muted">
                            {formatDateTimeVN(ev.startTime)}
                            {ev.groupName ? ` • ${ev.groupName}` : ''}
                          </div>
                        </button>
                      ))}
                    </div>
                  )}
                </div>

                <div>
                  <h4 className="mb-2 flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
                    <CheckSquare className="h-3.5 w-3.5" /> Công việc cần chú ý
                  </h4>
                  {data.stats.upcomingTasks.length === 0 ? (
                    <p className="text-xs text-muted">Không có việc quá hạn / đến hạn.</p>
                  ) : (
                    <div className="space-y-1.5">
                      {data.stats.upcomingTasks.map((t) => (
                        <button
                          key={t.id}
                          type="button"
                          onClick={() => {
                            onClose();
                            onOpenTask?.(t.id);
                          }}
                          className="w-full rounded-lg border border-border bg-bg px-3 py-2 text-left text-xs transition hover:border-primary"
                        >
                          <div className="flex items-center justify-between gap-2 font-semibold">
                            <span className="truncate">{t.title}</span>
                            {t.overdue && (
                              <span className="shrink-0 rounded bg-danger/15 px-1.5 py-0.5 text-[10px] text-danger">
                                Quá hạn
                              </span>
                            )}
                          </div>
                          <div className="mt-0.5 text-[11px] text-muted">
                            {t.dueAt ? formatDateTimeVN(t.dueAt) : 'Chưa đặt hạn'}
                            {t.groupName ? ` • ${t.groupName}` : ''}
                          </div>
                        </button>
                      ))}
                    </div>
                  )}
                </div>
              </div>
            </div>
          ) : null}
        </div>
      </div>
    </div>
  );
}
