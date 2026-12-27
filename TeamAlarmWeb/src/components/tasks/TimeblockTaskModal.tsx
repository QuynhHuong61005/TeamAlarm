import { type FormEvent, useEffect, useState } from 'react';
import { CalendarClock, Loader2, X } from 'lucide-react';
import type { CalendarEvent, TaskItem } from '../../types/api';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { EVENT_COLORS } from '../../lib/permissions';
import { TASK_PRIORITY_DOT, canCreateGroupTask } from '../../lib/taskUtils';
import { fromLocalInputToIsoOffset, toLocalInputValue } from '../../lib/dateUtils';

interface TimeblockTaskModalProps {
  open: boolean;
  task: TaskItem | null;
  onClose: () => void;
  onCreated: (task: TaskItem, event: CalendarEvent) => void;
}

export function TimeblockTaskModal({ open, task, onClose, onCreated }: TimeblockTaskModalProps) {
  const groups = useAppStore((s) => s.groups);
  const pushToast = useAppStore((s) => s.pushToast);

  const [title, setTitle] = useState('');
  const [scope, setScope] = useState<'PERSONAL' | 'GROUP'>('PERSONAL');
  const [startLocal, setStartLocal] = useState('');
  const [endLocal, setEndLocal] = useState('');
  const [color, setColor] = useState('#2563EB');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open || !task) return;
    const baseStart = new Date();
    baseStart.setMinutes(Math.ceil(baseStart.getMinutes() / 30) * 30, 0, 0);
    if (baseStart.getTime() < Date.now() + 15 * 60_000) {
      baseStart.setHours(baseStart.getHours() + 1);
    }
    const baseEnd = new Date(baseStart.getTime() + 60 * 60_000);
    setTitle(`[Task] ${task.title}`.slice(0, 150));
    setScope('PERSONAL');
    setStartLocal(toLocalInputValue(baseStart));
    setEndLocal(toLocalInputValue(baseEnd));
    setColor(TASK_PRIORITY_DOT[task.priority] || '#2563EB');
  }, [open, task]);

  if (!open || !task) return null;

  const canGroupScope = task.groupId != null && canCreateGroupTask(groups, task.groupId);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    const startIso = fromLocalInputToIsoOffset(startLocal);
    const endIso = fromLocalInputToIsoOffset(endLocal);
    if (!startIso || !endIso) {
      pushToast('Vui lòng chọn thời gian bắt đầu và kết thúc hợp lệ.', 'warning');
      return;
    }
    if (new Date(endIso).getTime() <= new Date(startIso).getTime()) {
      pushToast('Giờ kết thúc phải sau giờ bắt đầu.', 'warning');
      return;
    }
    setSaving(true);
    try {
      const resp = await wsClient.request<{ task: TaskItem; event: CalendarEvent }>(
        'TASK_TIMEBLOCK_CREATE',
        {
          taskId: task.id,
          startTime: startIso,
          endTime: endIso,
          scope,
          title: title.trim() || undefined,
          color,
        },
      );
      pushToast('Đã tạo khung giờ làm việc trên Lịch!', 'success');
      onCreated(resp.data.task, resp.data.event);
      onClose();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tạo khung giờ làm việc', 'error');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-[65] flex items-center justify-center p-4">
      <div className="fixed inset-0 bg-black/40 backdrop-blur-[1px]" onClick={onClose} />
      <form
        onSubmit={handleSubmit}
        role="dialog"
        aria-modal="true"
        className="relative z-10 w-full max-w-md rounded-2xl border border-border bg-surface p-5 shadow-2xl"
      >
        <div className="mb-4 flex items-center justify-between">
          <h2 className="flex items-center gap-2 text-base font-bold text-fg">
            <CalendarClock className="h-4 w-4 text-primary" />
            Lên khung giờ làm việc
          </h2>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-3.5 text-sm">
          <div>
            <label className="mb-1 block text-xs font-semibold text-muted">Tiêu đề trên lịch</label>
            <input
              type="text"
              required
              maxLength={150}
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
            />
          </div>

          {canGroupScope && (
            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Hiển thị trên lịch</label>
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => setScope('PERSONAL')}
                  className={`rounded-xl border px-3 py-2 text-xs font-semibold transition ${
                    scope === 'PERSONAL'
                      ? 'border-primary bg-primary/10 text-primary'
                      : 'border-border bg-bg text-muted'
                  }`}
                >
                  Lịch cá nhân (Riêng tư)
                </button>
                <button
                  type="button"
                  onClick={() => setScope('GROUP')}
                  className={`rounded-xl border px-3 py-2 text-xs font-semibold transition ${
                    scope === 'GROUP'
                      ? 'border-primary bg-primary/10 text-primary'
                      : 'border-border bg-bg text-muted'
                  }`}
                >
                  Lịch nhóm ({task.groupName})
                </button>
              </div>
            </div>
          )}

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Bắt đầu</label>
              <input
                type="datetime-local"
                required
                value={startLocal}
                onChange={(e) => setStartLocal(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-semibold text-muted">Kết thúc</label>
              <input
                type="datetime-local"
                required
                value={endLocal}
                onChange={(e) => setEndLocal(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
              />
            </div>
          </div>

          <div>
            <label className="mb-1 block text-xs font-semibold text-muted">Màu sắc</label>
            <div className="flex flex-wrap gap-2">
              {EVENT_COLORS.map((c) => (
                <button
                  key={c}
                  type="button"
                  onClick={() => setColor(c)}
                  className={`h-6 w-6 rounded-full transition ${
                    color === c ? 'ring-2 ring-primary ring-offset-2 ring-offset-surface' : ''
                  }`}
                  style={{ backgroundColor: c }}
                />
              ))}
            </div>
          </div>
        </div>

        <div className="mt-5 flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl border border-border px-4 py-2 text-sm font-medium text-fg hover:bg-surface-2"
          >
            Hủy
          </button>
          <button
            type="submit"
            disabled={saving}
            className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
          >
            {saving && <Loader2 className="h-4 w-4 animate-spin" />}
            Lưu lên Lịch
          </button>
        </div>
      </form>
    </div>
  );
}
