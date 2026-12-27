import { type ChangeEvent, useEffect, useState } from 'react';
import {
  CalendarPlus,
  Check,
  Copy,
  Download,
  ExternalLink,
  Link2,
  Loader2,
  RefreshCw,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import { getBrowserTimeZone } from '../../lib/aiDraftMapper';
import { formatDateTimeVN } from '../../lib/dateUtils';
import { canCreateInGroup } from '../../lib/permissions';
import type { CalendarFeedSettings, IcsImportPreviewItem } from '../../types/api';

interface CalendarIcsModalProps {
  open: boolean;
  onClose: () => void;
  onImported: () => Promise<void>;
}

export function CalendarIcsModal({ open, onClose, onImported }: CalendarIcsModalProps) {
  const groups = useAppStore((s) => s.groups);
  const pushToast = useAppStore((s) => s.pushToast);

  const [tab, setTab] = useState<'export' | 'import' | 'feed'>('export');

  // Export state
  const [exportScope, setExportScope] = useState<'ALL' | 'PERSONAL' | 'GROUP'>('ALL');
  const [exportGroupId, setExportGroupId] = useState<string>('');

  // Import state
  const [importGroupId, setImportGroupId] = useState<string>('');
  const [importLoading, setImportLoading] = useState(false);
  const [committing, setCommitting] = useState(false);
  const [previewItems, setPreviewItems] = useState<IcsImportPreviewItem[]>([]);
  const [previewWarnings, setPreviewWarnings] = useState<string[]>([]);
  const [selectedIndexes, setSelectedIndexes] = useState<Set<number>>(new Set());

  // Feed state
  const [feed, setFeed] = useState<CalendarFeedSettings | null>(null);
  const [feedLoading, setFeedLoading] = useState(false);
  const [copiedFeed, setCopiedFeed] = useState(false);

  const groupList = Array.from(groups.values());
  const creatableGroups = groupList.filter((g) => canCreateInGroup(g));

  useEffect(() => {
    if (!open) return;
    if (tab === 'feed') {
      setFeedLoading(true);
      apiClient
        .getCalendarFeedSettings()
        .then(setFeed)
        .catch(() => {})
        .finally(() => setFeedLoading(false));
    }
  }, [open, tab]);

  if (!open) return null;

  const handleDownloadExport = () => {
    const url = apiClient.getExportIcsUrl({
      scope: exportScope,
      groupId: exportScope === 'GROUP' && exportGroupId ? Number(exportGroupId) : null,
    });
    const a = document.createElement('a');
    a.href = url;
    a.download = 'teamalarm-calendar.ics';
    document.body.appendChild(a);
    a.click();
    a.remove();
    pushToast('Đang tải tệp lịch .ics...', 'info');
  };

  const handleSelectImportFile = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setImportLoading(true);
    setPreviewItems([]);
    setPreviewWarnings([]);
    try {
      const res = await apiClient.previewIcsImport(
        file,
        importGroupId ? Number(importGroupId) : null,
        getBrowserTimeZone(),
      );
      setPreviewItems(res.items || []);
      setPreviewWarnings(res.warnings || []);
      const defaultSelected = new Set<number>();
      (res.items || []).forEach((it, idx) => {
        if (!it.duplicate) defaultSelected.add(idx);
      });
      setSelectedIndexes(defaultSelected);
      if ((res.items || []).length === 0) {
        pushToast('Không tìm thấy sự kiện hợp lệ trong tệp .ics.', 'warning');
      }
    } catch (err) {
      pushToast(err instanceof ApiRequestError ? err.message : 'Không thể đọc tệp .ics', 'error');
    } finally {
      setImportLoading(false);
    }
  };

  const handleCommitImport = async () => {
    const chosen = previewItems.filter((_, idx) => selectedIndexes.has(idx));
    if (chosen.length === 0) {
      pushToast('Vui lòng chọn ít nhất 1 sự kiện để nhập.', 'warning');
      return;
    }
    setCommitting(true);
    try {
      const res = await apiClient.commitIcsImport({
        targetGroupId: importGroupId ? Number(importGroupId) : null,
        items: chosen.map((c) => ({
          title: c.title,
          description: c.description,
          location: c.location,
          startTime: c.startTime,
          endTime: c.endTime,
          recurrenceRule: c.recurrenceRule,
          reminders: c.reminders,
        })),
      });
      await onImported();
      pushToast(
        `Đã nhập ${res.importedCount} sự kiện${res.skippedCount > 0 ? ` (bỏ qua ${res.skippedCount})` : ''}!`,
        res.importedCount > 0 ? 'success' : 'warning',
      );
      setPreviewItems([]);
      setSelectedIndexes(new Set());
      onClose();
    } catch (err) {
      pushToast(err instanceof ApiRequestError ? err.message : 'Lỗi khi nhập lịch .ics', 'error');
    } finally {
      setCommitting(false);
    }
  };

  const fullFeedUrl = feed?.feedPath ? `${window.location.origin}${feed.feedPath}` : '';

  const handleRotateFeed = async () => {
    setFeedLoading(true);
    try {
      const res = await apiClient.rotateCalendarFeed({
        includePersonal: feed?.includePersonal ?? true,
        includeGroups: feed?.includeGroups ?? true,
      });
      setFeed(res);
      pushToast(feed?.exists ? 'Đã đổi link đồng bộ lịch mới!' : 'Đã tạo link đồng bộ lịch!', 'success');
    } catch (err) {
      pushToast(err instanceof ApiRequestError ? err.message : 'Không thể tạo link feed', 'error');
    } finally {
      setFeedLoading(false);
    }
  };

  const handleToggleFeed = async (patch: Partial<{ enabled: boolean; includePersonal: boolean; includeGroups: boolean }>) => {
    if (!feed?.exists) return;
    setFeedLoading(true);
    try {
      const res = await apiClient.updateCalendarFeedSettings({
        enabled: patch.enabled ?? feed.enabled,
        includePersonal: patch.includePersonal ?? feed.includePersonal,
        includeGroups: patch.includeGroups ?? feed.includeGroups,
      });
      setFeed(res);
    } catch (err) {
      pushToast(err instanceof ApiRequestError ? err.message : 'Không thể cập nhật cài đặt feed', 'error');
    } finally {
      setFeedLoading(false);
    }
  };

  const handleRevokeFeed = async () => {
    setFeedLoading(true);
    try {
      await apiClient.revokeCalendarFeed();
      setFeed({ exists: false, enabled: false, includePersonal: true, includeGroups: true, feedPath: null });
      pushToast('Đã thu hồi liên kết đồng bộ lịch.', 'success');
    } catch (err) {
      pushToast(err instanceof ApiRequestError ? err.message : 'Không thể thu hồi feed', 'error');
    } finally {
      setFeedLoading(false);
    }
  };

  const handleCopyFeed = async () => {
    if (!fullFeedUrl) return;
    try {
      await navigator.clipboard.writeText(fullFeedUrl);
      setCopiedFeed(true);
      setTimeout(() => setCopiedFeed(false), 1800);
      pushToast('Đã sao chép đường dẫn iCal Feed!', 'success');
    } catch {
      pushToast('Không thể sao chép tự động, vui lòng bôi đen URL.', 'warning');
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4 backdrop-blur-xs">
      <div className="ta-glass-strong animate-popover-in flex max-h-[88vh] w-full max-w-xl flex-col rounded-3xl">
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <CalendarPlus className="h-5 w-5 text-primary" />
            <h2 className="text-base font-semibold">Xuất / Nhập &amp; Đồng bộ .ics</h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="flex gap-1 border-b border-border px-5 pt-3">
          {[
            { id: 'export', label: 'Xuất file .ics' },
            { id: 'import', label: 'Nhập file .ics' },
            { id: 'feed', label: 'Link đồng bộ (Feed)' },
          ].map((t) => (
            <button
              key={t.id}
              type="button"
              onClick={() => setTab(t.id as 'export' | 'import' | 'feed')}
              className={`border-b-2 px-3 pb-2.5 text-xs font-semibold transition ${
                tab === t.id
                  ? 'border-primary text-primary'
                  : 'border-transparent text-muted hover:text-fg'
              }`}
            >
              {t.label}
            </button>
          ))}
        </div>

        <div className="flex-1 overflow-y-auto p-5">
          {tab === 'export' && (
            <div className="space-y-4">
              <p className="text-xs text-muted">
                Xuất lịch chuẩn RFC 5545 (giữ nguyên quy tắc lặp RRULE và nhắc nhở VALARM) để mở bằng Google Calendar, Apple Calendar hoặc Outlook.
              </p>
              <div className="space-y-2">
                <label className="block text-xs font-semibold text-muted">Phạm vi xuất lịch</label>
                <select
                  value={exportScope}
                  onChange={(e) => setExportScope(e.target.value as 'ALL' | 'PERSONAL' | 'GROUP')}
                  className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
                >
                  <option value="ALL">Tất cả lịch (Cá nhân + Tất cả nhóm)</option>
                  <option value="PERSONAL">Chỉ lịch cá nhân</option>
                  {groupList.length > 0 && <option value="GROUP">Một nhóm cụ thể</option>}
                </select>
              </div>
              {exportScope === 'GROUP' && (
                <div className="space-y-2">
                  <label className="block text-xs font-semibold text-muted">Chọn nhóm</label>
                  <select
                    value={exportGroupId}
                    onChange={(e) => setExportGroupId(e.target.value)}
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
                  >
                    <option value="">-- Chọn nhóm --</option>
                    {groupList.map((g) => (
                      <option key={g.id} value={g.id}>
                        {g.name}
                      </option>
                    ))}
                  </select>
                </div>
              )}
              <button
                type="button"
                disabled={exportScope === 'GROUP' && !exportGroupId}
                onClick={handleDownloadExport}
                className="inline-flex items-center gap-2 rounded-xl bg-primary px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-primary-hover disabled:opacity-50"
              >
                <Download className="h-4 w-4" /> Tải xuống tệp .ics
              </button>
            </div>
          )}

          {tab === 'import' && (
            <div className="space-y-4">
              <div className="space-y-2">
                <label className="block text-xs font-semibold text-muted">Nhập vào lịch đích</label>
                <select
                  value={importGroupId}
                  onChange={(e) => {
                    setImportGroupId(e.target.value);
                    setPreviewItems([]);
                  }}
                  className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
                >
                  <option value="">Lịch cá nhân</option>
                  {creatableGroups.map((g) => (
                    <option key={g.id} value={g.id}>
                      Nhóm: {g.name}
                    </option>
                  ))}
                </select>
              </div>

              <label className="flex cursor-pointer flex-col items-center justify-center rounded-xl border border-dashed border-border bg-bg/60 px-4 py-6 text-center transition hover:border-primary">
                <Upload className="h-6 w-6 text-primary" />
                <span className="mt-2 text-sm font-medium">Chọn tệp .ics (tối đa 2 MB)</span>
                <span className="mt-0.5 text-xs text-muted">
                  Tự xem trước và đánh dấu sự kiện bị trùng trước khi nhập
                </span>
                <input
                  type="file"
                  accept=".ics,text/calendar"
                  className="hidden"
                  onChange={handleSelectImportFile}
                />
              </label>

              {importLoading && (
                <div className="flex items-center justify-center gap-2 py-4 text-xs text-muted">
                  <Loader2 className="h-4 w-4 animate-spin text-primary" /> Đang phân tích tệp .ics...
                </div>
              )}

              {previewWarnings.length > 0 && (
                <div className="rounded-xl border border-warning/40 bg-amber-500/10 p-3 text-xs text-amber-900 dark:text-amber-200">
                  {previewWarnings.map((w, i) => (
                    <div key={i}>• {w}</div>
                  ))}
                </div>
              )}

              {previewItems.length > 0 && (
                <div className="space-y-2">
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-semibold">
                      Xem trước ({selectedIndexes.size}/{previewItems.length} đã chọn)
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        if (selectedIndexes.size === previewItems.length) {
                          setSelectedIndexes(new Set());
                        } else {
                          setSelectedIndexes(new Set(previewItems.map((_, i) => i)));
                        }
                      }}
                      className="font-semibold text-primary hover:underline"
                    >
                      {selectedIndexes.size === previewItems.length ? 'Bỏ chọn tất cả' : 'Chọn tất cả'}
                    </button>
                  </div>
                  <div className="max-h-56 space-y-1.5 overflow-y-auto rounded-xl border border-border bg-bg p-2">
                    {previewItems.map((it, idx) => (
                      <label
                        key={idx}
                        className="flex cursor-pointer items-start gap-2.5 rounded-lg p-2 text-xs hover:bg-surface"
                      >
                        <input
                          type="checkbox"
                          checked={selectedIndexes.has(idx)}
                          onChange={(e) => {
                            const next = new Set(selectedIndexes);
                            if (e.target.checked) next.add(idx);
                            else next.delete(idx);
                            setSelectedIndexes(next);
                          }}
                          className="mt-0.5 h-4 w-4 accent-primary"
                        />
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-1.5 font-semibold text-fg">
                            <span className="truncate">{it.title}</span>
                            {it.duplicate && (
                              <span className="rounded bg-amber-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-amber-700 dark:text-amber-300">
                                Có thể trùng
                              </span>
                            )}
                            {it.recurrenceRule && (
                              <span className="rounded bg-primary/10 px-1.5 py-0.5 text-[10px] font-semibold text-primary">
                                Lặp lại
                              </span>
                            )}
                          </div>
                          <div className="text-[11px] text-muted">
                            {formatDateTimeVN(it.startTime)} → {formatDateTimeVN(it.endTime)}
                          </div>
                        </div>
                      </label>
                    ))}
                  </div>
                  <button
                    type="button"
                    disabled={committing || selectedIndexes.size === 0}
                    onClick={handleCommitImport}
                    className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-primary py-2.5 text-sm font-semibold text-white transition hover:bg-primary-hover disabled:opacity-50"
                  >
                    {committing && <Loader2 className="h-4 w-4 animate-spin" />}
                    Nhập {selectedIndexes.size} sự kiện đã chọn
                  </button>
                </div>
              )}
            </div>
          )}

          {tab === 'feed' && (
            <div className="space-y-4">
              <p className="text-xs text-muted">
                Dán liên kết bí mật dưới đây vào <strong>Google Calendar</strong> (&ldquo;Từ URL&rdquo;) hoặc <strong>Apple Calendar</strong> (&ldquo;New Calendar Subscription&rdquo;) để tự động cập nhật lịch định kỳ.
              </p>

              {feedLoading ? (
                <div className="flex items-center justify-center py-8 text-xs text-muted">
                  <Loader2 className="mr-2 h-4 w-4 animate-spin text-primary" /> Đang tải...
                </div>
              ) : !feed?.exists ? (
                <button
                  type="button"
                  onClick={handleRotateFeed}
                  className="inline-flex items-center gap-2 rounded-xl bg-primary px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-primary-hover"
                >
                  <Link2 className="h-4 w-4" /> Tạo liên kết đồng bộ bí mật
                </button>
              ) : (
                <div className="space-y-4">
                  <div className="flex items-center gap-2">
                    <input
                      type="text"
                      readOnly
                      value={fullFeedUrl}
                      className="flex-1 rounded-xl border border-border bg-bg px-3 py-2 font-mono text-xs outline-none"
                    />
                    <button
                      type="button"
                      onClick={handleCopyFeed}
                      className="inline-flex shrink-0 items-center gap-1 rounded-xl border border-border bg-surface px-3 py-2 text-xs font-semibold hover:bg-surface-2"
                    >
                      {copiedFeed ? <Check className="h-3.5 w-3.5 text-success" /> : <Copy className="h-3.5 w-3.5" />}
                      {copiedFeed ? 'Đã chép' : 'Copy'}
                    </button>
                  </div>

                  <div className="space-y-2 rounded-xl border border-border bg-bg p-3 text-xs">
                    <label className="flex cursor-pointer items-center justify-between">
                      <span>Bật liên kết đồng bộ</span>
                      <input
                        type="checkbox"
                        checked={feed.enabled}
                        onChange={(e) => handleToggleFeed({ enabled: e.target.checked })}
                        className="h-4 w-4 accent-primary"
                      />
                    </label>
                    <label className="flex cursor-pointer items-center justify-between">
                      <span>Bao gồm lịch cá nhân</span>
                      <input
                        type="checkbox"
                        checked={feed.includePersonal}
                        onChange={(e) => handleToggleFeed({ includePersonal: e.target.checked })}
                        className="h-4 w-4 accent-primary"
                      />
                    </label>
                    <label className="flex cursor-pointer items-center justify-between">
                      <span>Bao gồm lịch các nhóm</span>
                      <input
                        type="checkbox"
                        checked={feed.includeGroups}
                        onChange={(e) => handleToggleFeed({ includeGroups: e.target.checked })}
                        className="h-4 w-4 accent-primary"
                      />
                    </label>
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    <button
                      type="button"
                      onClick={handleRotateFeed}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-surface px-3 py-1.5 text-xs font-semibold hover:bg-surface-2"
                    >
                      <RefreshCw className="h-3.5 w-3.5" /> Đổi URL bí mật mới
                    </button>
                    <a
                      href={fullFeedUrl}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-surface px-3 py-1.5 text-xs font-semibold hover:bg-surface-2"
                    >
                      <ExternalLink className="h-3.5 w-3.5" /> Mở kiểm tra
                    </a>
                    <button
                      type="button"
                      onClick={handleRevokeFeed}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-danger/30 bg-danger/10 px-3 py-1.5 text-xs font-semibold text-danger hover:bg-danger/20"
                    >
                      <Trash2 className="h-3.5 w-3.5" /> Thu hồi link
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
