import { AlertTriangle, Clock, Loader2, MapPin, Sparkles, Video } from 'lucide-react';
import type {
  AiConflictItem,
  ConflictCheckResponse,
  GroupSummary,
} from '../../../types/api';
import { EVENT_COLORS } from '../../../lib/permissions';
import { resolveMeetingLink } from '../../../lib/meetingLink';
import { formatTimeVN } from '../../../lib/dateUtils';

interface EventDetailsTabProps {
  isCreate: boolean;
  editable: boolean;
  aiEnabled: boolean;
  creatableGroups: GroupSummary[];
  title: string;
  setTitle: (v: string) => void;
  groupId: string;
  setGroupId: (v: string) => void;
  location: string;
  setLocation: (v: string) => void;
  meetingUrl: string;
  setMeetingUrl: (v: string) => void;
  description: string;
  setDescription: (v: string) => void;
  startLocal: string;
  setStartLocal: (v: string) => void;
  endLocal: string;
  setEndLocal: (v: string) => void;
  color: string;
  setColor: (v: string) => void;
  conflictLoading: boolean;
  conflictResult: ConflictCheckResponse | null;
  onOpenFindFreeTime: () => void;
  aiPrompt: string;
  setAiPrompt: (v: string) => void;
  aiLoading: boolean;
  aiError: string;
  aiWarnings: string[];
  aiConflicts: AiConflictItem[];
  aiConflictsStale: boolean;
  onRunAi: () => void;
  markAiConflictsStale: () => void;
}

export function EventDetailsTab({
  isCreate,
  editable,
  aiEnabled,
  creatableGroups,
  title,
  setTitle,
  groupId,
  setGroupId,
  location,
  setLocation,
  meetingUrl,
  setMeetingUrl,
  description,
  setDescription,
  startLocal,
  setStartLocal,
  endLocal,
  setEndLocal,
  color,
  setColor,
  conflictLoading,
  conflictResult,
  onOpenFindFreeTime,
  aiPrompt,
  setAiPrompt,
  aiLoading,
  aiError,
  aiWarnings,
  aiConflicts,
  aiConflictsStale,
  onRunAi,
  markAiConflictsStale,
}: EventDetailsTabProps) {
  const detectedLink = resolveMeetingLink(meetingUrl, null);

  return (
    <div className="space-y-4">
      {/* Inline AI Assistant bar */}
      {aiEnabled && editable && (
        <div className="rounded-xl border border-primary/25 bg-primary/5 p-3">
          <div className="flex items-center gap-2">
            <Sparkles className="h-4 w-4 shrink-0 text-primary" />
            <input
              type="text"
              value={aiPrompt}
              onChange={(e) => setAiPrompt(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') {
                  e.preventDefault();
                  onRunAi();
                }
              }}
              placeholder={
                isCreate
                  ? 'VD: Họp sprint sáng mai 9h-10h trên Google Meet...'
                  : 'VD: Dời sang chiều mai 14h và nhắc trước 30 phút...'
              }
              className="min-w-0 flex-1 bg-transparent text-xs text-fg placeholder:text-muted outline-none"
            />
            <button
              type="button"
              disabled={!aiPrompt.trim() || aiLoading}
              onClick={onRunAi}
              className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-primary px-2.5 py-1 text-[11px] font-semibold text-white transition hover:bg-primary-hover disabled:opacity-50"
            >
              {aiLoading && <Loader2 className="h-3 w-3 animate-spin" />}
              Áp dụng
            </button>
          </div>
          {aiError && <p className="mt-2 text-[11px] text-danger">{aiError}</p>}
          {aiWarnings.length > 0 && (
            <ul className="mt-2 space-y-0.5 text-[11px] text-amber-700 dark:text-amber-300">
              {aiWarnings.map((w, i) => (
                <li key={i}>• {w}</li>
              ))}
            </ul>
          )}
          {aiConflicts.length > 0 && !aiConflictsStale && (
            <div className="mt-2 rounded-lg bg-amber-500/10 px-2.5 py-1.5 text-[11px] text-amber-800 dark:text-amber-200">
              AI phát hiện trùng {aiConflicts.length} lịch hiện có: {aiConflicts.map((c) => c.title).join(', ')}
            </div>
          )}
        </div>
      )}

      {/* Title */}
      <div>
        <label className="mb-1 block text-xs font-semibold text-muted">Tiêu đề *</label>
        <input
          type="text"
          required
          maxLength={150}
          disabled={!editable}
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          placeholder="Nhập tên cuộc họp hoặc sự kiện..."
          className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm font-medium text-fg outline-none transition focus:border-primary disabled:opacity-65"
        />
      </div>

      {/* Scope */}
      <div>
        <label className="mb-1 block text-xs font-semibold text-muted">Phạm vi lịch</label>
        <select
          disabled={!isCreate || !editable}
          value={groupId}
          onChange={(e) => setGroupId(e.target.value)}
          className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
        >
          <option value="">Lịch cá nhân</option>
          {creatableGroups.map((g) => (
            <option key={g.id} value={g.id}>
              Nhóm: {g.name} ({g.currentUserRole})
            </option>
          ))}
        </select>
      </div>

      {/* Start / End */}
      <div className="grid gap-3 sm:grid-cols-2">
        <div>
          <label className="mb-1 block text-xs font-semibold text-muted">Bắt đầu *</label>
          <input
            type="datetime-local"
            required
            disabled={!editable}
            value={startLocal}
            onChange={(e) => {
              setStartLocal(e.target.value);
              markAiConflictsStale();
            }}
            className="ta-tabular w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
          />
        </div>
        <div>
          <label className="mb-1 block text-xs font-semibold text-muted">Kết thúc *</label>
          <input
            type="datetime-local"
            required
            disabled={!editable}
            value={endLocal}
            onChange={(e) => {
              setEndLocal(e.target.value);
              markAiConflictsStale();
            }}
            className="ta-tabular w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
          />
        </div>
      </div>

      {/* Live Conflict Detection + FindFreeTime */}
      {editable && (conflictLoading || conflictResult?.hasConflicts || groupId !== '') && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs">
          <div className="flex min-w-0 items-center gap-2">
            {conflictLoading ? (
              <>
                <Loader2 className="h-3.5 w-3.5 animate-spin text-muted" />
                <span className="text-muted">Đang kiểm tra trùng lịch...</span>
              </>
            ) : conflictResult?.hasConflicts ? (
              <>
                <AlertTriangle className="h-3.5 w-3.5 shrink-0 text-amber-500" />
                <span className="text-amber-800 dark:text-amber-300">
                  Trùng lịch: {conflictResult.hardConflictCount} bận cứng
                  {conflictResult.tentativeConflictCount > 0
                    ? `, ${conflictResult.tentativeConflictCount} có thể`
                    : ''}
                  {conflictResult.memberConflicts?.[0]?.conflicts?.[0] &&
                    ` (${conflictResult.memberConflicts[0].conflicts[0].title} ${formatTimeVN(conflictResult.memberConflicts[0].conflicts[0].startTime)})`}
                </span>
              </>
            ) : (
              <span className="text-emerald-600 dark:text-emerald-400">
                ✓ Không có xung đột lịch trong khung giờ này.
              </span>
            )}
          </div>
          {groupId !== '' && (
            <button
              type="button"
              onClick={onOpenFindFreeTime}
              className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-surface px-2.5 py-1 text-[11px] font-semibold text-primary border border-border transition hover:bg-primary/10"
            >
              <Clock className="h-3 w-3" /> Tìm giờ trống
            </button>
          )}
        </div>
      )}

      {/* Location */}
      <div>
        <label className="mb-1 flex items-center gap-1.5 text-xs font-semibold text-muted">
          <MapPin className="h-3.5 w-3.5" /> Địa điểm
        </label>
        <input
          type="text"
          maxLength={150}
          disabled={!editable}
          value={location}
          onChange={(e) => setLocation(e.target.value)}
          placeholder="Phòng họp A302, Online..."
          className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
        />
      </div>

      {/* Meeting URL */}
      <div>
        <div className="mb-1 flex items-center justify-between gap-2">
          <label className="flex items-center gap-1.5 text-xs font-semibold text-muted">
            <Video className="h-3.5 w-3.5" /> Link phòng họp trực tuyến
          </label>
          {detectedLink && (
            <span className="rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-semibold text-primary">
              Đã nhận diện: {detectedLink.label}
            </span>
          )}
        </div>
        <input
          type="url"
          disabled={!editable}
          value={meetingUrl}
          onChange={(e) => setMeetingUrl(e.target.value)}
          placeholder="https://meet.google.com/... hoặc https://zoom.us/j/..."
          className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
        />
        {meetingUrl.trim() !== '' && !detectedLink && (
          <p className="mt-1 text-[11px] text-amber-600 dark:text-amber-400">
            Link họp nên bắt đầu bằng http:// hoặc https://
          </p>
        )}
      </div>

      {/* Color swatches */}
      <div>
        <label className="mb-1.5 block text-xs font-semibold text-muted">Màu sắc nhấn</label>
        <div className="flex flex-wrap gap-2">
          {EVENT_COLORS.map((hex) => (
            <button
              key={hex}
              type="button"
              disabled={!editable}
              onClick={() => setColor(hex)}
              style={{ backgroundColor: hex }}
              className={`h-7 w-7 rounded-full transition disabled:opacity-60 ${
                color.toUpperCase() === hex.toUpperCase()
                  ? 'ring-2 ring-fg ring-offset-2 ring-offset-surface'
                  : 'opacity-85 hover:opacity-100'
              }`}
              aria-label={`Chọn màu ${hex}`}
            />
          ))}
        </div>
      </div>

      {/* Description */}
      <div>
        <label className="mb-1 block text-xs font-semibold text-muted">Mô tả &amp; Chương trình họp</label>
        <textarea
          rows={3}
          disabled={!editable}
          value={description}
          onChange={(e) => setDescription(e.target.value)}
          placeholder="Ghi chú nội dung, tài liệu cần chuẩn bị..."
          className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm text-fg outline-none transition focus:border-primary disabled:opacity-65"
        />
      </div>
    </div>
  );
}
