import { type FormEvent, useEffect, useState } from 'react';
import {
  AlertTriangle,
  Bell,
  CalendarClock,
  Check,
  CheckCircle2,
  CheckSquare,
  Hand,
  Link2,
  Loader2,
  Lock,
  Plus,
  RefreshCw,
  Send,
  Sparkles,
  Trash2,
  Unlink,
  X,
} from 'lucide-react';
import { UserAvatar } from '../common/UserAvatar';
import type {
  ReminderChannel,
  TaskChecklistItem,
  TaskItem,
  TaskPriority,
  TaskReminderSlot,
  TaskStatus,
} from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { wsClient, WsApiError } from '../../lib/wsClient';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import {
  TASK_PRIORITY_LABELS,
  TASK_STATUS_LABELS,
  canClaimTask,
  canCreateGroupTask,
  canDeleteTask,
  canEditChecklist,
  canEditTask,
  canPingTask,
  canTimeblockTask,
  canToggleChecklist,
  canUnlinkTimeblock,
  canUpdateTaskStatus,
  isTaskOverdue,
  remainingTaskPingSeconds,
  shouldSuggestCompleteTask,
} from '../../lib/taskUtils';
import { formatDateTimeVN, fromLocalInputToIsoOffset, toLocalInputValue } from '../../lib/dateUtils';
import { TimeblockTaskModal } from './TimeblockTaskModal';

interface TaskModalProps {
  open: boolean;
  mode: 'create' | 'detail';
  task: TaskItem | null;
  initialGroupId?: number | null;
  initialEventId?: number | null;
  initialDueAt?: Date | null;
  externalUpdateVersion?: number | null;
  onClose: () => void;
  onSaved: () => Promise<void>;
  onReloadTask: (taskId: number) => Promise<TaskItem | null>;
  onOpenEvent?: (eventId: number) => void;
}

const REMINDER_PRESETS = [0, 15, 30, 60, 180, 1440];

function formatPreset(min: number): string {
  if (min === 0) return 'Đúng giờ hạn';
  if (min >= 1440) return `${min / 1440} ngày trước`;
  if (min >= 60) return `${min / 60} giờ trước`;
  return `${min} phút trước`;
}

export function TaskModal({
  open,
  mode,
  task,
  initialGroupId,
  initialEventId,
  initialDueAt,
  externalUpdateVersion,
  onClose,
  onSaved,
  onReloadTask,
  onOpenEvent,
}: TaskModalProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const groupMembers = useAppStore((s) => s.groupMembers);
  const appConfig = useAppStore((s) => s.appConfig);
  const upsertTask = useAppStore((s) => s.upsertTask);
  const removeTask = useAppStore((s) => s.removeTask);
  const pushToast = useAppStore((s) => s.pushToast);

  const isCreate = mode === 'create';

  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [groupId, setGroupId] = useState<string>('');
  const [assigneeId, setAssigneeId] = useState<string>('');
  const [priority, setPriority] = useState<TaskPriority>('MEDIUM');
  const [status, setStatus] = useState<TaskStatus>('TODO');
  const [dueLocal, setDueLocal] = useState('');
  const [version, setVersion] = useState(1);
  const [reminders, setReminders] = useState<TaskReminderSlot[]>([
    { remindBeforeMinutes: 30, channel: 'WEBSOCKET' },
  ]);
  const [checklist, setChecklist] = useState<TaskChecklistItem[]>([]);
  const [newChecklistTitle, setNewChecklistTitle] = useState('');
  const [draftChecklist, setDraftChecklist] = useState<string[]>([]);

  const [saving, setSaving] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [conflictBanner, setConflictBanner] = useState<string | null>(null);
  const [timeblockOpen, setTimeblockOpen] = useState(false);
  const [pingNowTick, setPingNowTick] = useState(() => Date.now());
  const [pinging, setPinging] = useState(false);
  const [aiSuggesting, setAiSuggesting] = useState(false);
  const [aiSuggestedItems, setAiSuggestedItems] = useState<string[]>([]);
  const [aiSelectedItems, setAiSelectedItems] = useState<Set<number>>(new Set());

  const pingCooldown = task ? remainingTaskPingSeconds(task.lastPingedAt, pingNowTick) : 0;

  useEffect(() => {
    if (pingCooldown <= 0) return;
    const t = window.setInterval(() => setPingNowTick(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, [pingCooldown]);

  useEffect(() => {
    if (!open) return;
    setConflictBanner(null);
    setNewChecklistTitle('');
    setAiSuggestedItems([]);
    setAiSelectedItems(new Set());
    setDraftChecklist([]);

    if (isCreate) {
      setTitle('');
      setDescription('');
      setGroupId(initialGroupId != null ? String(initialGroupId) : '');
      setAssigneeId(initialGroupId != null ? '' : String(user?.id ?? ''));
      setPriority('MEDIUM');
      setStatus('TODO');
      setDueLocal(initialDueAt ? toLocalInputValue(initialDueAt) : '');
      setVersion(1);
      setReminders([{ remindBeforeMinutes: 30, channel: 'WEBSOCKET' }]);
      setChecklist([]);
    } else if (task) {
      setTitle(task.title);
      setDescription(task.description || '');
      setGroupId(task.groupId != null ? String(task.groupId) : '');
      setAssigneeId(task.assigneeId != null ? String(task.assigneeId) : '');
      setPriority(task.priority);
      setStatus(task.status);
      setDueLocal(task.dueAt ? toLocalInputValue(new Date(task.dueAt)) : '');
      setVersion(Number(task.version || 1));
      setChecklist(task.checklistItems || []);
      setReminders(
        (task.reminders || []).map((r) => ({
          remindBeforeMinutes: r.remindBeforeMinutes,
          channel: r.channel,
        })),
      );
    }
  }, [open, isCreate, task, initialGroupId, initialDueAt, user?.id]);

  useEffect(() => {
    if (!open || isCreate || !task || externalUpdateVersion == null) return;
    if (externalUpdateVersion > version) {
      setConflictBanner(
        `Công việc này vừa được cập nhật lên phiên bản v${externalUpdateVersion}.`,
      );
    }
  }, [open, isCreate, task, externalUpdateVersion, version]);

  if (!open) return null;

  const creatableGroups = Array.from(groups.values()).filter((g) =>
    canCreateGroupTask(groups, g.id),
  );
  const selectedGroupIdNum = groupId ? Number(groupId) : null;
  const memberOptions = selectedGroupIdNum != null ? groupMembers.get(selectedGroupIdNum) || [] : [];

  const editable = isCreate || (task != null && canEditTask(task, user, groups));
  const statusEditable = !isCreate && task != null && canUpdateTaskStatus(task, user, groups);
  const canDelete = !isCreate && task != null && canDeleteTask(task, user, groups);
  const canEditCl = isCreate || (task != null && canEditChecklist(task, user, groups));
  const canToggleCl = !isCreate && task != null && canToggleChecklist(task, user, groups);
  const allowClaim = !isCreate && task != null && canClaimTask(task, user, groups);
  const allowTimeblock =
    !isCreate && task != null && canTimeblockTask(task, user, groups) && !task.scheduledEventId && !task.hasPrivateTimeblock;
  const allowUnlink = !isCreate && task != null && canUnlinkTimeblock(task, user, groups);
  const allowPing = !isCreate && task != null && canPingTask(task, user, groups);
  const showCompleteSuggestion = !isCreate && task != null && shouldSuggestCompleteTask(status, checklist);
  const overdue = !isCreate && task != null && isTaskOverdue({ status, dueAt: task.dueAt });

  const handleReload = async () => {
    if (!task) return;
    const fresh = await onReloadTask(task.id);
    if (fresh) {
      setConflictBanner(null);
      setTitle(fresh.title);
      setDescription(fresh.description || '');
      setPriority(fresh.priority);
      setStatus(fresh.status);
      setAssigneeId(fresh.assigneeId != null ? String(fresh.assigneeId) : '');
      setDueLocal(fresh.dueAt ? toLocalInputValue(new Date(fresh.dueAt)) : '');
      setVersion(Number(fresh.version || 1));
      setChecklist(fresh.checklistItems || []);
      setReminders(
        (fresh.reminders || []).map((r) => ({
          remindBeforeMinutes: r.remindBeforeMinutes,
          channel: r.channel,
        })),
      );
      pushToast('Đã nạp dữ liệu mới nhất!', 'success');
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!editable) return;
    setSaving(true);
    try {
      const dueIso = dueLocal ? fromLocalInputToIsoOffset(dueLocal) : null;
      if (isCreate) {
        const resp = await wsClient.request<{ task: TaskItem }>('TASK_CREATE', {
          groupId: selectedGroupIdNum,
          eventId: initialEventId ?? null,
          assigneeId: selectedGroupIdNum != null && assigneeId ? Number(assigneeId) : null,
          title: title.trim(),
          description: description.trim() || null,
          priority,
          dueAt: dueIso,
          reminders: dueIso ? reminders : [],
          checklistTitles: draftChecklist,
        });
        upsertTask(resp.data.task);
        pushToast('Đã tạo công việc mới!', 'success');
        await onSaved();
        onClose();
      } else if (task) {
        const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE', {
          taskId: task.id,
          expectedVersion: version,
          title: title.trim(),
          description: description.trim() || null,
          priority,
          status,
          assigneeId: selectedGroupIdNum != null && assigneeId ? Number(assigneeId) : null,
          clearAssignee: selectedGroupIdNum != null && !assigneeId,
          dueAt: dueIso,
          clearDueAt: !dueIso,
          reminders: dueIso ? reminders : [],
        });
        upsertTask(resp.data.task);
        pushToast('Đã lưu thay đổi công việc!', 'success');
        await onSaved();
        onClose();
      }
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'VERSION_CONFLICT') {
        setConflictBanner(err.message);
      } else {
        pushToast(err instanceof Error ? err.message : 'Không thể lưu công việc', 'error');
      }
    } finally {
      setSaving(false);
    }
  };

  const handleQuickStatus = async (nextStatus: TaskStatus) => {
    if (!task) return;
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: task.id,
        expectedVersion: version,
        status: nextStatus,
      });
      upsertTask(resp.data.task);
      setStatus(resp.data.task.status);
      setVersion(Number(resp.data.task.version || version));
      pushToast(`Đã chuyển sang "${TASK_STATUS_LABELS[nextStatus]}"`, 'success');
      await onSaved();
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'VERSION_CONFLICT') {
        setConflictBanner(err.message);
      } else {
        pushToast(err instanceof Error ? err.message : 'Không thể cập nhật trạng thái', 'error');
      }
    }
  };

  const handleClaim = async () => {
    if (!task) return;
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_CLAIM', {
        taskId: task.id,
        expectedVersion: version,
      });
      upsertTask(resp.data.task);
      setAssigneeId(resp.data.task.assigneeId != null ? String(resp.data.task.assigneeId) : '');
      setVersion(Number(resp.data.task.version || version));
      pushToast('Đã nhận phụ trách công việc này!', 'success');
      await onSaved();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể nhận việc', 'error');
    }
  };

  const handleDelete = async () => {
    if (!task || !window.confirm(`Xóa vĩnh viễn công việc "${task.title}"?`)) return;
    setDeleting(true);
    try {
      await wsClient.request('TASK_DELETE', { taskId: task.id });
      removeTask(task.id);
      pushToast('Đã xóa công việc.', 'info');
      await onSaved();
      onClose();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa công việc', 'error');
    } finally {
      setDeleting(false);
    }
  };

  const handleAddChecklist = async () => {
    const clean = newChecklistTitle.trim();
    if (!clean) return;
    if (isCreate) {
      setDraftChecklist((prev) => [...prev, clean]);
      setNewChecklistTitle('');
      return;
    }
    if (!task) return;
    try {
      const resp = await wsClient.request<{ item: TaskChecklistItem; taskVersion: number }>(
        'TASK_CHECKLIST_ADD',
        { taskId: task.id, title: clean },
      );
      setChecklist((prev) => [...prev, resp.data.item]);
      setVersion(Number(resp.data.taskVersion || version));
      setNewChecklistTitle('');
      await onSaved();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể thêm việc con', 'error');
    }
  };

  const handleToggleChecklist = async (item: TaskChecklistItem) => {
    if (!task) return;
    try {
      const resp = await wsClient.request<{ item: TaskChecklistItem; taskVersion: number }>(
        'TASK_CHECKLIST_UPDATE',
        { taskId: task.id, itemId: item.id, isCompleted: !item.completed },
      );
      setChecklist((prev) => prev.map((it) => (it.id === item.id ? resp.data.item : it)));
      setVersion(Number(resp.data.taskVersion || version));
      await onSaved();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật việc con', 'error');
    }
  };

  const handleDeleteChecklist = async (itemId: number) => {
    if (!task) return;
    try {
      await wsClient.request('TASK_CHECKLIST_DELETE', { taskId: task.id, itemId });
      setChecklist((prev) => prev.filter((it) => it.id !== itemId));
      await onSaved();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa việc con', 'error');
    }
  };

  const handleUnlinkTimeblock = async () => {
    if (!task) return;
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_TIMEBLOCK_UNLINK', {
        taskId: task.id,
      });
      upsertTask(resp.data.task);
      await onReloadTask(task.id);
      await onSaved();
      pushToast('Đã gỡ liên kết khung giờ làm việc.', 'info');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể gỡ khung giờ', 'error');
    }
  };

  const handlePing = async () => {
    if (!task) return;
    setPinging(true);
    try {
      await wsClient.request('TASK_PING', { taskId: task.id });
      setPingNowTick(Date.now());
      await onReloadTask(task.id);
      pushToast('Đã gửi Ping thúc tiến độ!', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể Ping thúc', 'warning');
    } finally {
      setPinging(false);
    }
  };

  return (
    <>
      <div className="fixed inset-0 z-[60] flex items-center justify-center p-4">
        <div className="fixed inset-0 bg-black/40 backdrop-blur-[1px]" onClick={onClose} />
        <div
          role="dialog"
          aria-modal="true"
          className="ta-glass-strong animate-popover-in relative z-10 flex max-h-[90vh] w-full max-w-xl flex-col overflow-hidden rounded-3xl"
        >
          {/* Header */}
          <div className="flex items-center justify-between border-b border-border px-5 py-3.5">
            <div className="flex items-center gap-2">
              <CheckSquare className="h-4 w-4 text-primary" />
              <h2 className="text-base font-bold text-fg">
                {isCreate ? 'Tạo công việc mới' : 'Chi tiết công việc'}
              </h2>
              {overdue && (
                <span className="rounded-md bg-rose-500 px-2 py-0.5 text-[10px] font-bold text-white">
                  QUÁ HẠN
                </span>
              )}
            </div>
            <button
              type="button"
              onClick={onClose}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          <form onSubmit={handleSubmit} className="flex-1 overflow-y-auto p-5 space-y-4">
            {conflictBanner && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-500/40 bg-amber-500/10 px-3.5 py-2.5 text-xs text-amber-800 dark:text-amber-200">
                <span className="inline-flex items-center gap-1.5 font-medium">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  {conflictBanner}
                </span>
                <button
                  type="button"
                  onClick={handleReload}
                  className="inline-flex items-center gap-1 rounded-lg bg-amber-500 px-2.5 py-1 font-semibold text-white hover:bg-amber-600"
                >
                  <RefreshCw className="h-3 w-3" /> Nạp mới nhất
                </button>
              </div>
            )}

            {showCompleteSuggestion && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-500/40 bg-emerald-500/10 px-3.5 py-2.5 text-xs text-emerald-800 dark:text-emerald-200">
                <span className="inline-flex items-center gap-1.5 font-semibold">
                  <CheckCircle2 className="h-4 w-4 shrink-0" />
                  Tất cả việc con đã xong — Đánh dấu hoàn thành công việc?
                </span>
                <button
                  type="button"
                  onClick={() => void handleQuickStatus('DONE')}
                  className="rounded-lg bg-emerald-600 px-2.5 py-1 font-semibold text-white hover:bg-emerald-700"
                >
                  Hoàn thành ngay
                </button>
              </div>
            )}

            {/* Source linked event banner */}
            {!isCreate && task?.linkedEvent && (
              <div className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg px-3 py-2 text-xs">
                <span className="inline-flex items-center gap-1.5 truncate text-muted">
                  <Link2 className="h-3.5 w-3.5 text-primary shrink-0" />
                  <span>Action Item từ:</span>
                  <span className="truncate font-semibold text-fg">{task.linkedEvent.title}</span>
                </span>
                {onOpenEvent && (
                  <button
                    type="button"
                    onClick={() => {
                      onClose();
                      onOpenEvent(task.linkedEvent!.id);
                    }}
                    className="shrink-0 font-semibold text-primary hover:underline"
                  >
                    Mở sự kiện
                  </button>
                )}
              </div>
            )}

            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Tiêu đề</label>
              <input
                type="text"
                required
                disabled={!editable}
                maxLength={150}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="VD: Hoàn thiện báo cáo chương 3"
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label className="mb-1 block text-xs font-semibold text-muted">Phạm vi</label>
                <select
                  disabled={!isCreate || initialEventId != null}
                  value={groupId}
                  onChange={(e) => {
                    setGroupId(e.target.value);
                    setAssigneeId(e.target.value ? '' : String(user?.id ?? ''));
                  }}
                  className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                >
                  <option value="">Cá nhân</option>
                  {creatableGroups.map((g) => (
                    <option key={g.id} value={g.id}>
                      Nhóm: {g.name}
                    </option>
                  ))}
                  {!isCreate && task?.groupId != null && !creatableGroups.some((g) => Number(g.id) === Number(task.groupId)) && (
                    <option value={task.groupId}>Nhóm: {task.groupName}</option>
                  )}
                </select>
              </div>

              <div>
                <label className="mb-1 block text-xs font-semibold text-muted">Người phụ trách</label>
                {selectedGroupIdNum == null ? (
                  <div className="flex items-center gap-2 rounded-xl border border-border bg-bg px-3 py-2 text-sm text-muted">
                    <UserAvatar
                      userId={user?.id}
                      avatarUrl={user?.avatarUrl}
                      name={user?.fullName || user?.username}
                      size="xs"
                    />
                    <span className="truncate">{user?.fullName || 'Chính bạn'} (Cá nhân)</span>
                  </div>
                ) : (
                  <div className="flex items-center gap-2">
                    {assigneeId && (() => {
                      const selMember = memberOptions.find((m) => String(m.userId) === assigneeId);
                      const avUrl = selMember?.avatarUrl ?? (task && String(task.assigneeId) === assigneeId ? task.assigneeAvatarUrl : null);
                      const avName = selMember?.fullName ?? (task && String(task.assigneeId) === assigneeId ? task.assigneeFullName : '');
                      return (
                        <UserAvatar
                          userId={Number(assigneeId)}
                          avatarUrl={avUrl}
                          name={avName}
                          size="sm"
                        />
                      );
                    })()}
                    <select
                      disabled={!editable}
                      value={assigneeId}
                      onChange={(e) => setAssigneeId(e.target.value)}
                      className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                    >
                      <option value="">Chưa phân công</option>
                      {memberOptions.map((m) => (
                        <option key={m.userId} value={m.userId}>
                          {m.fullName} ({m.roleCode})
                        </option>
                      ))}
                    </select>
                    {allowClaim && (
                      <button
                        type="button"
                        onClick={handleClaim}
                        className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-primary px-2.5 py-2 text-xs font-semibold text-white hover:bg-primary-hover"
                      >
                        <Hand className="h-3.5 w-3.5" /> Nhận
                      </button>
                    )}
                  </div>
                )}
              </div>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <div>
                <label className="mb-1 block text-xs font-semibold text-muted">Độ ưu tiên</label>
                <select
                  disabled={!editable}
                  value={priority}
                  onChange={(e) => setPriority(e.target.value as TaskPriority)}
                  className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                >
                  {(['LOW', 'MEDIUM', 'HIGH', 'URGENT'] as TaskPriority[]).map((p) => (
                    <option key={p} value={p}>
                      {TASK_PRIORITY_LABELS[p]}
                    </option>
                  ))}
                </select>
              </div>

              {!isCreate && (
                <div>
                  <label className="mb-1 block text-xs font-semibold text-muted">Trạng thái</label>
                  <select
                    disabled={!statusEditable}
                    value={status}
                    onChange={(e) => {
                      const next = e.target.value as TaskStatus;
                      if (editable) {
                        setStatus(next);
                      } else {
                        void handleQuickStatus(next);
                      }
                    }}
                    className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                  >
                    <option value="TODO">Cần làm</option>
                    <option value="IN_PROGRESS">Đang làm</option>
                    <option value="DONE">Đã xong</option>
                    {(editable || (task && canUpdateTaskStatus(task, user, groups, 'CANCELLED'))) && (
                      <option value="CANCELLED">Đã hủy</option>
                    )}
                  </select>
                </div>
              )}

              <div className={isCreate ? 'sm:col-span-2' : ''}>
                <label className="mb-1 block text-xs font-semibold text-muted">Hạn chót (tùy chọn)</label>
                <input
                  type="datetime-local"
                  disabled={!editable}
                  value={dueLocal}
                  onChange={(e) => setDueLocal(e.target.value)}
                  className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                />
              </div>
            </div>

            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Mô tả</label>
              <textarea
                rows={2}
                disabled={!editable}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                placeholder="Ghi chú chi tiết, yêu cầu đầu ra..."
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            {/* Reminders */}
            {dueLocal && (
              <div className="rounded-xl border border-border bg-bg/60 p-3">
                <div className="mb-2 flex items-center justify-between">
                  <span className="flex items-center gap-1.5 text-xs font-semibold text-muted">
                    <Bell className="h-3.5 w-3.5 text-primary" /> Mốc nhắc trước hạn (tối đa 5)
                  </span>
                  {editable && reminders.length < 5 && (
                    <button
                      type="button"
                      onClick={() =>
                        setReminders((prev) => [...prev, { remindBeforeMinutes: 15, channel: 'WEBSOCKET' }])
                      }
                      className="inline-flex items-center gap-1 text-xs font-semibold text-primary hover:underline"
                    >
                      <Plus className="h-3.5 w-3.5" /> Thêm mốc
                    </button>
                  )}
                </div>
                {reminders.length === 0 ? (
                  <p className="text-xs text-muted">Không có mốc nhắc trước hạn.</p>
                ) : (
                  <div className="space-y-1.5">
                    {reminders.map((r, idx) => (
                      <div key={idx} className="flex items-center gap-2">
                        <select
                          disabled={!editable}
                          value={r.remindBeforeMinutes}
                          onChange={(e) =>
                            setReminders((prev) =>
                              prev.map((item, i) =>
                                i === idx ? { ...item, remindBeforeMinutes: Number(e.target.value) } : item,
                              ),
                            )
                          }
                          className="flex-1 rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs outline-none"
                        >
                          {REMINDER_PRESETS.map((m) => (
                            <option key={m} value={m}>
                              {formatPreset(m)}
                            </option>
                          ))}
                        </select>
                        <select
                          disabled={!editable}
                          value={r.channel}
                          onChange={(e) =>
                            setReminders((prev) =>
                              prev.map((item, i) =>
                                i === idx ? { ...item, channel: e.target.value as ReminderChannel } : item,
                              ),
                            )
                          }
                          className="rounded-lg border border-border bg-surface px-2 py-1.5 text-xs outline-none"
                        >
                          <option value="WEBSOCKET">Web</option>
                          {appConfig.mailEnabled && <option value="EMAIL">Email</option>}
                          {appConfig.mailEnabled && <option value="BOTH">Web + Email</option>}
                        </select>
                        {editable && (
                          <button
                            type="button"
                            onClick={() => setReminders((prev) => prev.filter((_, i) => i !== idx))}
                            className="rounded-lg p-1 text-muted hover:bg-danger/10 hover:text-danger"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}

            {/* Sub-checklist */}
            <div className="rounded-xl border border-border bg-bg/60 p-3">
              <div className="mb-2 flex items-center justify-between gap-2">
                <span className="flex items-center gap-1.5 text-xs font-semibold text-muted">
                  <CheckSquare className="h-3.5 w-3.5 text-primary" />
                  Việc con ({isCreate ? draftChecklist.length : `${checklist.filter((c) => c.completed).length}/${checklist.length}`})
                </span>
                {appConfig.aiEnabled && canEditCl && (
                  <button
                    type="button"
                    disabled={aiSuggesting || !title.trim()}
                    onClick={async () => {
                      setAiSuggesting(true);
                      try {
                        const existing = isCreate ? draftChecklist : checklist.map((c) => c.title);
                        const res = await apiClient.suggestTaskChecklist({
                          title: title.trim(),
                          description: description.trim() || undefined,
                          existingItems: existing,
                        });
                        setAiSuggestedItems(res.items || []);
                        setAiSelectedItems(new Set((res.items || []).map((_, i) => i)));
                        if ((res.items || []).length === 0) {
                          pushToast('AI chưa tìm thêm được bước việc con mới.', 'info');
                        }
                      } catch (err) {
                        pushToast(
                          err instanceof ApiRequestError ? err.message : 'Không thể gợi ý checklist bằng AI',
                          'error',
                        );
                      } finally {
                        setAiSuggesting(false);
                      }
                    }}
                    className="inline-flex items-center gap-1 rounded-lg border border-primary/30 bg-primary/8 px-2 py-1 text-[11px] font-semibold text-primary transition hover:bg-primary/15 disabled:opacity-50"
                  >
                    {aiSuggesting ? (
                      <Loader2 className="h-3 w-3 animate-spin" />
                    ) : (
                      <Sparkles className="h-3 w-3" />
                    )}
                    AI gợi ý
                  </button>
                )}
              </div>

              {aiSuggestedItems.length > 0 && (
                <div className="mb-2.5 space-y-2 rounded-lg border border-primary/25 bg-primary/5 p-2.5 text-xs">
                  <div className="flex items-center justify-between font-semibold text-primary">
                    <span>Chọn các bước gợi ý ({aiSelectedItems.size}/{aiSuggestedItems.length})</span>
                    <button
                      type="button"
                      onClick={() => setAiSuggestedItems([])}
                      className="text-muted hover:text-fg"
                    >
                      Đóng
                    </button>
                  </div>
                  <div className="space-y-1">
                    {aiSuggestedItems.map((sug, idx) => (
                      <label key={idx} className="flex cursor-pointer items-center gap-2">
                        <input
                          type="checkbox"
                          checked={aiSelectedItems.has(idx)}
                          onChange={(e) => {
                            const next = new Set(aiSelectedItems);
                            if (e.target.checked) next.add(idx);
                            else next.delete(idx);
                            setAiSelectedItems(next);
                          }}
                          className="h-3.5 w-3.5 accent-primary"
                        />
                        <span className="text-fg">{sug}</span>
                      </label>
                    ))}
                  </div>
                  <button
                    type="button"
                    disabled={aiSelectedItems.size === 0}
                    onClick={async () => {
                      const picked = aiSuggestedItems.filter((_, i) => aiSelectedItems.has(i));
                      if (isCreate) {
                        setDraftChecklist((prev) => [...prev, ...picked]);
                      } else if (task) {
                        for (const itemTitle of picked) {
                          try {
                            const r = await wsClient.request<{ item: TaskChecklistItem }>('TASK_CHECKLIST_ADD', {
                              taskId: task.id,
                              title: itemTitle,
                            });
                            if (r.data.item) setChecklist((prev) => [...prev, r.data.item]);
                          } catch {
                            // ignore individual error
                          }
                        }
                        await onSaved();
                      }
                      setAiSuggestedItems([]);
                      setAiSelectedItems(new Set());
                      pushToast(`Đã thêm ${picked.length} bước việc con!`, 'success');
                    }}
                    className="inline-flex items-center gap-1 rounded-lg bg-primary px-2.5 py-1 text-[11px] font-semibold text-white hover:bg-primary-hover disabled:opacity-50"
                  >
                    <Plus className="h-3 w-3" /> Thêm {aiSelectedItems.size} mục đã chọn
                  </button>
                </div>
              )}

              <div className="space-y-1.5">
                {isCreate
                  ? draftChecklist.map((text, idx) => (
                      <div key={idx} className="flex items-center justify-between rounded-lg bg-surface px-2.5 py-1.5 text-xs">
                        <span>{text}</span>
                        <button
                          type="button"
                          onClick={() => setDraftChecklist((prev) => prev.filter((_, i) => i !== idx))}
                          className="text-muted hover:text-danger"
                        >
                          <X className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    ))
                  : checklist.map((item) => (
                      <div key={item.id} className="flex items-center gap-2 rounded-lg bg-surface px-2.5 py-1.5 text-xs">
                        <button
                          type="button"
                          disabled={!canToggleCl}
                          onClick={() => void handleToggleChecklist(item)}
                          className={`flex h-4 w-4 shrink-0 items-center justify-center rounded border ${
                            item.completed
                              ? 'border-emerald-500 bg-emerald-500 text-white'
                              : 'border-border bg-bg text-transparent'
                          } disabled:opacity-50`}
                        >
                          <Check className="h-3 w-3" />
                        </button>
                        <span className={`flex-1 ${item.completed ? 'line-through text-muted' : 'text-fg'}`}>
                          {item.title}
                        </span>
                        {canEditCl && (
                          <button
                            type="button"
                            onClick={() => void handleDeleteChecklist(item.id)}
                            className="text-muted hover:text-danger"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    ))}
              </div>

              {canEditCl && (
                <div className="mt-2 flex items-center gap-2">
                  <input
                    type="text"
                    value={newChecklistTitle}
                    onChange={(e) => setNewChecklistTitle(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') {
                        e.preventDefault();
                        void handleAddChecklist();
                      }
                    }}
                    placeholder="Thêm bước việc con..."
                    className="flex-1 rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs outline-none focus:border-primary"
                  />
                  <button
                    type="button"
                    onClick={() => void handleAddChecklist()}
                    className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2.5 py-1.5 text-xs font-semibold text-primary hover:bg-primary/20"
                  >
                    <Plus className="h-3.5 w-3.5" /> Thêm
                  </button>
                </div>
              )}
            </div>

            {/* Time-block Section */}
            {!isCreate && task && (
              <div className="rounded-xl border border-border bg-bg/60 p-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 text-xs font-semibold text-muted">
                    <CalendarClock className="h-3.5 w-3.5 text-primary" /> Khung giờ làm việc (Time-block)
                  </span>
                  {allowTimeblock && (
                    <button
                      type="button"
                      onClick={() => setTimeblockOpen(true)}
                      className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2.5 py-1 text-xs font-semibold text-primary hover:bg-primary/20"
                    >
                      <Plus className="h-3.5 w-3.5" /> Lên khung giờ
                    </button>
                  )}
                </div>
                {task.hasPrivateTimeblock ? (
                  <div className="mt-2 flex items-center gap-2 text-xs text-muted">
                    <Lock className="h-3.5 w-3.5" />
                    Người phụ trách đã xếp khung giờ riêng trên lịch cá nhân của họ.
                  </div>
                ) : task.scheduledEvent ? (
                  <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded-lg bg-surface px-3 py-2 text-xs">
                    <div>
                      <div className="font-semibold text-fg">{task.scheduledEvent.title}</div>
                      <div className="text-muted">
                        {formatDateTimeVN(task.scheduledEvent.startTime)}
                      </div>
                    </div>
                    <div className="flex items-center gap-2">
                      {onOpenEvent && (
                        <button
                          type="button"
                          onClick={() => {
                            onClose();
                            onOpenEvent(task.scheduledEvent!.id);
                          }}
                          className="font-semibold text-primary hover:underline"
                        >
                          Mở lịch
                        </button>
                      )}
                      {allowUnlink && (
                        <button
                          type="button"
                          onClick={() => void handleUnlinkTimeblock()}
                          className="inline-flex items-center gap-1 rounded px-1.5 py-1 text-muted hover:bg-danger/10 hover:text-danger"
                          title="Gỡ liên kết (không xóa sự kiện)"
                        >
                          <Unlink className="h-3 w-3" /> Gỡ
                        </button>
                      )}
                    </div>
                  </div>
                ) : (
                  <p className="mt-1.5 text-xs text-muted">Chưa xếp khung giờ làm việc trên lịch.</p>
                )}
              </div>
            )}

            {/* Footer Actions */}
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border pt-3">
              <div className="flex items-center gap-2">
                {canDelete && (
                  <button
                    type="button"
                    disabled={deleting}
                    onClick={handleDelete}
                    className="inline-flex items-center gap-1 rounded-xl border border-danger/30 px-3 py-2 text-xs font-semibold text-danger hover:bg-danger/10 disabled:opacity-50"
                  >
                    {deleting ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Trash2 className="h-3.5 w-3.5" />}
                    Xóa
                  </button>
                )}
                {allowPing && (
                  <button
                    type="button"
                    disabled={pingCooldown > 0 || pinging}
                    onClick={handlePing}
                    className="inline-flex items-center gap-1 rounded-xl border border-rose-500/35 bg-rose-500/10 px-3 py-2 text-xs font-semibold text-rose-600 hover:bg-rose-500 hover:text-white disabled:opacity-50 dark:text-rose-300"
                  >
                    {pinging ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Send className="h-3.5 w-3.5" />}
                    {pingCooldown > 0 ? `Chờ ${pingCooldown}s` : 'Ping thúc'}
                  </button>
                )}
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={onClose}
                  className="rounded-xl border border-border px-4 py-2 text-sm font-medium text-fg hover:bg-surface-2"
                >
                  Đóng
                </button>
                {editable && (
                  <button
                    type="submit"
                    disabled={saving}
                    className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
                  >
                    {saving && <Loader2 className="h-4 w-4 animate-spin" />}
                    {isCreate ? 'Tạo công việc' : 'Lưu thay đổi'}
                  </button>
                )}
              </div>
            </div>
          </form>
        </div>
      </div>

      <TimeblockTaskModal
        open={timeblockOpen}
        task={task}
        onClose={() => setTimeblockOpen(false)}
        onCreated={async (updatedTask) => {
          upsertTask(updatedTask);
          await onReloadTask(updatedTask.id);
          await onSaved();
        }}
      />
    </>
  );
}
