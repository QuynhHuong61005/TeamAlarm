import { useState } from 'react';
import {
  BellRing,
  Check,
  CheckCircle2,
  Loader2,
  Plus,
  Send,
  Sparkles,
  Users,
} from 'lucide-react';
import type {
  AiActionItemDraft,
  AlarmFiringSummary,
  AlarmRecipientItem,
  CalendarEvent,
  GroupMember,
  TaskItem,
} from '../../../types/api';
import { apiClient } from '../../../lib/apiClient';
import { getBrowserTimeZone } from '../../../lib/aiDraftMapper';
import { wsClient } from '../../../lib/wsClient';
import { RSVP_LABELS } from '../../../lib/permissions';
import { formatTimeVN } from '../../../lib/dateUtils';
import { UserAvatar } from '../../common/UserAvatar';
import { useAppStore } from '../../../store/useAppStore';

interface EventActionsTabProps {
  event: CalendarEvent;
  actionEventId: number;
  actionItems: TaskItem[];
  setActionItems: React.Dispatch<React.SetStateAction<TaskItem[]>>;
  groupMembers: GroupMember[];
  alarmFiring: AlarmFiringSummary | null;
  alarmRoster: AlarmRecipientItem[];
  canPingAlarm: boolean;
  pingingUserId: number | null;
  pingCooldowns: Record<string, number>;
  onPingUser: (userId: number, fullName: string) => void;
  onOpenTask?: (taskId: number) => void;
}

export function EventActionsTab({
  event,
  actionEventId,
  actionItems,
  setActionItems,
  groupMembers,
  alarmFiring,
  alarmRoster,
  canPingAlarm,
  pingingUserId,
  pingCooldowns,
  onPingUser,
  onOpenTask,
}: EventActionsTabProps) {
  const user = useAppStore((s) => s.user);
  const pushToast = useAppStore((s) => s.pushToast);

  const [newTitle, setNewTitle] = useState('');
  const [newAssignee, setNewAssignee] = useState('');
  const [adding, setAdding] = useState(false);

  const [showExtract, setShowExtract] = useState(false);
  const [notes, setNotes] = useState('');
  const [extracting, setExtracting] = useState(false);
  const [drafts, setDrafts] = useState<Array<AiActionItemDraft & { selected: boolean }>>([]);
  const [savingDrafts, setSavingDrafts] = useState(false);

  const handleAddAction = async () => {
    const clean = newTitle.trim();
    if (!clean) return;
    setAdding(true);
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_CREATE', {
        groupId: event.groupId ?? null,
        eventId: actionEventId,
        assigneeId: event.groupId != null && newAssignee ? Number(newAssignee) : null,
        title: clean,
        priority: 'MEDIUM',
        dueAt: event.endTime || event.startTime,
      });
      setActionItems((prev) => [...prev, resp.data.task]);
      setNewTitle('');
      pushToast('Đã thêm việc cần làm!', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể thêm việc cần làm', 'error');
    } finally {
      setAdding(false);
    }
  };

  const handleToggleItem = async (item: TaskItem) => {
    const nextStatus = item.status === 'DONE' ? 'TODO' : 'DONE';
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: item.id,
        expectedVersion: item.version,
        status: nextStatus,
      });
      setActionItems((prev) => prev.map((t) => (t.id === item.id ? resp.data.task : t)));
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật việc', 'error');
    }
  };

  const handleExtractNotes = async () => {
    if (!notes.trim()) return;
    setExtracting(true);
    try {
      const resp = await apiClient.extractMeetingActionItems({
        eventId: actionEventId,
        notes: notes.trim(),
        timezone: getBrowserTimeZone(),
      });
      setDrafts((resp.items || []).map((item) => ({ ...item, selected: true })));
      if ((resp.items || []).length === 0) {
        pushToast('Không tìm thấy việc cần làm rõ ràng trong ghi chú.', 'info');
      }
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể trích xuất từ ghi chú', 'error');
    } finally {
      setExtracting(false);
    }
  };

  const handleSaveExtracted = async () => {
    const chosen = drafts.filter((d) => d.selected && d.title.trim());
    if (chosen.length === 0) return;
    setSavingDrafts(true);
    try {
      const created: TaskItem[] = [];
      for (const d of chosen) {
        const resp = await wsClient.request<{ task: TaskItem }>('TASK_CREATE', {
          groupId: event.groupId ?? null,
          eventId: actionEventId,
          assigneeId: event.groupId != null ? d.suggestedAssigneeId ?? null : null,
          title: d.title.trim(),
          priority: d.priority || 'MEDIUM',
          dueAt: d.dueAt || event.endTime || event.startTime,
        });
        created.push(resp.data.task);
      }
      setActionItems((prev) => [...prev, ...created]);
      setDrafts([]);
      setNotes('');
      setShowExtract(false);
      pushToast(`Đã tạo ${created.length} công việc từ ghi chú!`, 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể lưu các việc vừa trích xuất', 'error');
    } finally {
      setSavingDrafts(false);
    }
  };

  const participants = event.participants || [];
  const activeRoster = alarmRoster.filter((r) => r.state !== 'SUPERSEDED');

  return (
    <div className="space-y-5">
      {/* Action items section */}
      <section className="space-y-3 rounded-xl border border-border bg-bg/60 p-4">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">
            Việc cần làm sau họp ({actionItems.length})
          </h3>
          <button
            type="button"
            onClick={() => setShowExtract((v) => !v)}
            className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2.5 py-1 text-[11px] font-semibold text-primary hover:bg-primary/20"
          >
            <Sparkles className="h-3 w-3" />
            Trích từ ghi chú
          </button>
        </div>

        {showExtract && (
          <div className="space-y-2 rounded-xl border border-primary/25 bg-surface p-3">
            <textarea
              rows={3}
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              placeholder="Dán biên bản / ghi chú cuộc họp vào đây..."
              className="w-full rounded-lg border border-border bg-bg px-3 py-2 text-xs text-fg outline-none focus:border-primary"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                disabled={extracting || !notes.trim()}
                onClick={() => void handleExtractNotes()}
                className="inline-flex items-center gap-1 rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
              >
                {extracting && <Loader2 className="h-3 w-3 animate-spin" />}
                Phân tích ghi chú
              </button>
            </div>

            {drafts.length > 0 && (
              <div className="space-y-1.5 border-t border-border pt-2">
                {drafts.map((d, idx) => (
                  <label key={idx} className="flex items-center gap-2 rounded-lg bg-bg px-2 py-1.5 text-xs">
                    <input
                      type="checkbox"
                      checked={d.selected}
                      onChange={() =>
                        setDrafts((prev) =>
                          prev.map((item, i) => (i === idx ? { ...item, selected: !item.selected } : item)),
                        )
                      }
                    />
                    <span className="flex-1 truncate font-medium text-fg">{d.title}</span>
                    {d.suggestedAssigneeName && (
                      <span className="text-[11px] text-muted">{d.suggestedAssigneeName}</span>
                    )}
                  </label>
                ))}
                <button
                  type="button"
                  disabled={savingDrafts}
                  onClick={() => void handleSaveExtracted()}
                  className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white"
                >
                  {savingDrafts && <Loader2 className="h-3 w-3 animate-spin" />}
                  Thêm các mục đã chọn
                </button>
              </div>
            )}
          </div>
        )}

        {/* Quick add row */}
        <div className="flex flex-wrap gap-2">
          <input
            type="text"
            value={newTitle}
            onChange={(e) => setNewTitle(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                e.preventDefault();
                void handleAddAction();
              }
            }}
            placeholder="Thêm đầu việc mới..."
            className="min-w-40 flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-fg outline-none focus:border-primary"
          />
          {event.groupId != null && groupMembers.length > 0 && (
            <select
              value={newAssignee}
              onChange={(e) => setNewAssignee(e.target.value)}
              className="rounded-xl border border-border bg-surface px-2.5 py-1.5 text-xs text-fg outline-none focus:border-primary"
            >
              <option value="">Chưa gán</option>
              {groupMembers.map((m) => (
                <option key={m.userId} value={m.userId}>
                  {m.fullName}
                </option>
              ))}
            </select>
          )}
          <button
            type="button"
            disabled={adding || !newTitle.trim()}
            onClick={() => void handleAddAction()}
            className="inline-flex items-center gap-1 rounded-xl bg-primary px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
          >
            {adding ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Plus className="h-3.5 w-3.5" />}
            Thêm
          </button>
        </div>

        <div className="space-y-1.5">
          {actionItems.length === 0 ? (
            <p className="text-xs text-muted">Chưa có đầu việc nào gắn với sự kiện này.</p>
          ) : (
            actionItems.map((item) => {
              const done = item.status === 'DONE';
              return (
                <div
                  key={item.id}
                  className="flex items-center gap-2 rounded-lg border border-border bg-surface px-2.5 py-2 text-xs"
                >
                  <button
                    type="button"
                    onClick={() => void handleToggleItem(item)}
                    className={`flex h-4 w-4 shrink-0 items-center justify-center rounded border ${
                      done
                        ? 'border-emerald-500 bg-emerald-500 text-white'
                        : 'border-border bg-bg text-transparent hover:border-primary'
                    }`}
                  >
                    <Check className="h-3 w-3" />
                  </button>
                  <button
                    type="button"
                    onClick={() => onOpenTask?.(item.id)}
                    className={`flex-1 truncate text-left font-medium ${
                      done ? 'line-through text-muted' : 'text-fg hover:text-primary'
                    }`}
                  >
                    {item.title}
                  </button>
                  {item.assigneeFullName && (
                    <span className="shrink-0 text-[11px] text-muted">{item.assigneeFullName}</span>
                  )}
                </div>
              );
            })
          )}
        </div>
      </section>

      {/* Participants RSVP */}
      {event.groupId != null && participants.length > 0 && (
        <section className="space-y-2.5 rounded-xl border border-border bg-bg/60 p-4">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
            <Users className="h-3.5 w-3.5 text-primary" /> Thành viên &amp; RSVP ({participants.length})
          </h3>
          <div className="max-h-48 space-y-1.5 overflow-y-auto">
            {participants.map((p) => (
              <div
                key={p.userId}
                className="flex items-center justify-between gap-2 rounded-lg bg-surface px-2.5 py-1.5 text-xs"
              >
                <div className="flex min-w-0 items-center gap-2">
                  <UserAvatar
                    userId={p.userId}
                    avatarUrl={p.avatarUrl}
                    name={p.fullName || p.username}
                    size="sm"
                  />
                  <span className="truncate font-medium text-fg">{p.fullName}</span>
                </div>
                <span className="shrink-0 rounded-full bg-surface-2 px-2 py-0.5 text-[10px] font-semibold text-muted">
                  {RSVP_LABELS[p.rsvpStatus]}
                </span>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Alarm Readiness Roster */}
      {event.groupId != null && activeRoster.length > 0 && (
        <section className="space-y-2.5 rounded-xl border border-border bg-bg/60 p-4">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
            <BellRing className="h-3.5 w-3.5 text-primary" /> Điểm danh báo thức realtime
          </h3>
          <div className="space-y-1.5">
            {activeRoster.map((r) => {
              const cdSec = alarmFiring ? pingCooldowns[`${alarmFiring.id}:${r.userId}`] || 0 : 0;
              const canPingRow =
                canPingAlarm &&
                Number(r.userId) !== Number(user?.id) &&
                (r.state === 'PENDING' || r.state === 'SNOOZED');
              return (
                <div
                  key={r.userId}
                  className="flex items-center justify-between gap-2 rounded-lg bg-surface px-2.5 py-1.5 text-xs"
                >
                  <div className="flex min-w-0 items-center gap-2">
                    <UserAvatar
                      userId={r.userId}
                      avatarUrl={r.avatarUrl}
                      name={r.fullName}
                      size="sm"
                    />
                    <span className="truncate font-medium text-fg">{r.fullName}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    {r.state === 'ACKED' && (
                      <span className="inline-flex items-center gap-1 text-[10px] font-semibold text-emerald-600 dark:text-emerald-400">
                        <CheckCircle2 className="h-3 w-3" /> Sẵn sàng
                      </span>
                    )}
                    {r.state === 'SNOOZED' && (
                      <span className="text-[10px] font-medium text-amber-600 dark:text-amber-400">
                        Snooze{r.snoozeUntil ? ` tới ${formatTimeVN(r.snoozeUntil)}` : ''}
                      </span>
                    )}
                    {r.state === 'PENDING' && (
                      <span className="text-[10px] text-muted">Chưa phản hồi</span>
                    )}
                    {canPingRow && (
                      <button
                        type="button"
                        disabled={cdSec > 0 || pingingUserId === r.userId}
                        onClick={() => onPingUser(r.userId, r.fullName)}
                        className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2 py-0.5 text-[10px] font-semibold text-primary hover:bg-primary hover:text-white disabled:opacity-50"
                      >
                        {pingingUserId === r.userId ? (
                          <Loader2 className="h-2.5 w-2.5 animate-spin" />
                        ) : (
                          <Send className="h-2.5 w-2.5" />
                        )}
                        {cdSec > 0 ? `${cdSec}s` : 'Nhắc lại'}
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        </section>
      )}
    </div>
  );
}
