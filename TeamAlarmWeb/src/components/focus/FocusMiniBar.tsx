import { useEffect, useState } from 'react';
import {
  BellOff,
  BellRing,
  CheckCircle2,
  Coffee,
  Loader2,
  Maximize2,
  Pause,
  Play,
  Plus,
  Square,
  Timer,
  X,
} from 'lucide-react';
import { AnimatePresence, motion } from 'motion/react';
import { useFocusStore } from '../../store/useFocusStore';
import { useAppStore } from '../../store/useAppStore';
import { playAlarmChime } from '../../lib/alarmAudio';
import { shouldPlayAlarmSound } from '../../lib/userPreferences';
import { wsClient } from '../../lib/wsClient';
import { formatCountdownClock } from '../../lib/upNext';
import type { TaskItem } from '../../types/api';

export function FocusMiniBar() {
  const status = useFocusStore((s) => s.status);
  const zenOpen = useFocusStore((s) => s.zenOpen);
  const setZenOpen = useFocusStore((s) => s.setZenOpen);
  const durationSeconds = useFocusStore((s) => s.durationSeconds);
  const remainingSeconds = useFocusStore((s) => s.remainingSeconds);
  const title = useFocusStore((s) => s.title);
  const linkedTaskId = useFocusStore((s) => s.linkedTaskId);
  const quietToasts = useFocusStore((s) => s.quietToasts);
  const isBreak = useFocusStore((s) => s.isBreak);
  const pauseFocus = useFocusStore((s) => s.pauseFocus);
  const resumeFocus = useFocusStore((s) => s.resumeFocus);
  const extendMinutes = useFocusStore((s) => s.extendMinutes);
  const stopFocus = useFocusStore((s) => s.stopFocus);
  const dismissCompleted = useFocusStore((s) => s.dismissCompleted);
  const toggleQuietToasts = useFocusStore((s) => s.toggleQuietToasts);
  const startFocus = useFocusStore((s) => s.startFocus);
  const tick = useFocusStore((s) => s.tick);
  const hydrateFromStorage = useFocusStore((s) => s.hydrateFromStorage);

  const preferences = useAppStore((s) => s.preferences);
  const tasks = useAppStore((s) => s.tasks);
  const upsertTask = useAppStore((s) => s.upsertTask);
  const pushToast = useAppStore((s) => s.pushToast);

  const [completingTask, setCompletingTask] = useState(false);

  useEffect(() => {
    hydrateFromStorage();
  }, [hydrateFromStorage]);

  useEffect(() => {
    if (status !== 'RUNNING') return;
    const timer = window.setInterval(() => {
      const justCompleted = tick(Date.now());
      if (justCompleted && shouldPlayAlarmSound(preferences, false)) {
        playAlarmChime('GENTLE', preferences.alarmVolume);
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [status, tick, preferences]);

  const progressPct =
    durationSeconds > 0
      ? Math.max(0, Math.min(100, ((durationSeconds - remainingSeconds) / durationSeconds) * 100))
      : 100;

  const linkedTask = linkedTaskId != null ? tasks.get(Number(linkedTaskId)) : undefined;
  const canCompleteTask =
    linkedTask != null && linkedTask.status !== 'DONE' && linkedTask.status !== 'CANCELLED';

  const handleCompleteLinkedTask = async () => {
    if (!linkedTask) return;
    setCompletingTask(true);
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: linkedTask.id,
        expectedVersion: linkedTask.version,
        status: 'DONE',
      });
      if (resp.data.task) {
        upsertTask(resp.data.task);
      }
      pushToast(`Đã hoàn thành công việc "${linkedTask.title}"!`, 'success');
      dismissCompleted();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể đánh dấu hoàn thành task', 'error');
    } finally {
      setCompletingTask(false);
    }
  };

  const showBar = status !== 'IDLE' && !zenOpen;

  return (
    <AnimatePresence>
      {showBar && status === 'COMPLETED' && (
        <motion.div
          key="focus-bar-completed"
          initial={{ opacity: 0, y: 20, scale: 0.96 }}
          animate={{ opacity: 1, y: 0, scale: 1 }}
          exit={{ opacity: 0, y: 16, scale: 0.96 }}
          transition={{ duration: 0.22, ease: [0.16, 1, 0.3, 1] }}
          className="ta-glass-strong fixed inset-x-3 bottom-20 z-50 rounded-2xl border-emerald-500/40 p-3.5 sm:inset-x-auto sm:bottom-5 sm:right-5 sm:w-84 lg:bottom-5"
        >
          <div className="flex items-start justify-between gap-2">
            <div className="flex items-center gap-2">
              <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-emerald-500/15 text-emerald-600 dark:text-emerald-400">
                {isBreak ? <Coffee className="h-4 w-4" /> : <CheckCircle2 className="h-4 w-4" />}
              </span>
              <div className="min-w-0">
                <div className="text-xs font-semibold text-emerald-700 dark:text-emerald-300">
                  {isBreak ? 'Hết giờ nghỉ ngắn!' : 'Hoàn thành phiên tập trung!'}
                </div>
                <div className="truncate text-sm font-medium text-fg">{title}</div>
              </div>
            </div>
            <button
              type="button"
              onClick={dismissCompleted}
              className="flex h-7 w-7 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
              aria-label="Đóng"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          <div className="mt-3 flex flex-wrap gap-2">
            {!isBreak && canCompleteTask && (
              <button
                type="button"
                disabled={completingTask}
                onClick={handleCompleteLinkedTask}
                className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-emerald-700 disabled:opacity-60"
              >
                {completingTask ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <CheckCircle2 className="h-3.5 w-3.5" />
                )}
                Hoàn thành Task
              </button>
            )}
            {!isBreak && (
              <button
                type="button"
                onClick={() =>
                  startFocus({ durationMinutes: 5, title: 'Nghỉ ngắn 5 phút', isBreak: true })
                }
                className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs font-semibold text-fg transition hover:bg-surface-2"
              >
                <Coffee className="h-3.5 w-3.5 text-muted" />
                Nghỉ 5p
              </button>
            )}
            <button
              type="button"
              onClick={dismissCompleted}
              className="inline-flex items-center justify-center rounded-xl border border-border px-3 py-1.5 text-xs font-medium text-muted transition hover:bg-surface-2 hover:text-fg"
            >
              Đóng
            </button>
          </div>
        </motion.div>
      )}

      {showBar && status !== 'COMPLETED' && (
        <motion.div
          key="focus-bar-active"
          initial={{ opacity: 0, y: 20, scale: 0.96 }}
          animate={{ opacity: 1, y: 0, scale: 1 }}
          exit={{ opacity: 0, y: 16, scale: 0.96 }}
          transition={{ duration: 0.22, ease: [0.16, 1, 0.3, 1] }}
          className="ta-glass-strong fixed inset-x-3 bottom-20 z-50 overflow-hidden rounded-2xl sm:inset-x-auto sm:bottom-5 sm:right-5 sm:w-[360px] lg:bottom-5"
        >
          <div className="h-1 w-full bg-surface-2">
            <div
              className={`h-full transition-all duration-700 ${
                isBreak ? 'bg-emerald-500' : 'bg-gradient-to-r from-primary to-accent'
              }`}
              style={{ width: `${progressPct}%` }}
            />
          </div>

          <div className="flex items-center justify-between gap-2 px-3.5 py-2.5">
            <div className="flex min-w-0 items-center gap-2.5">
              <span
                className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-xl ${
                  isBreak
                    ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                    : 'bg-primary/12 text-primary'
                }`}
              >
                {isBreak ? <Coffee className="h-4 w-4" /> : <Timer className="h-4 w-4" />}
              </span>
              <div className="min-w-0">
                <div className="ta-tabular text-base font-bold leading-tight text-fg">
                  {formatCountdownClock(remainingSeconds * 1000)}
                </div>
                <div className="truncate text-[11px] text-muted">{title}</div>
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-1">
              <button
                type="button"
                onClick={() => setZenOpen(true)}
                title="Mở Focus Zen 3D toàn màn hình"
                className="flex h-7 w-7 items-center justify-center rounded-lg text-primary transition hover:bg-primary/12"
                aria-label="Mở Focus Zen 3D"
              >
                <Maximize2 className="h-3.5 w-3.5" />
              </button>

              <button
                type="button"
                onClick={toggleQuietToasts}
                title={
                  quietToasts
                    ? 'Đang ẩn toast thường khi Focus (báo thức thật vẫn nổ)'
                    : 'Đang hiện mọi thông báo toast'
                }
                className={`flex h-7 w-7 items-center justify-center rounded-lg transition ${
                  quietToasts
                    ? 'bg-violet-500/12 text-violet-600 dark:text-violet-300'
                    : 'text-muted hover:bg-surface-2 hover:text-fg'
                }`}
                aria-label="Bật/tắt chế độ yên lặng toast"
              >
                {quietToasts ? <BellOff className="h-3.5 w-3.5" /> : <BellRing className="h-3.5 w-3.5" />}
              </button>

              <button
                type="button"
                onClick={() => extendMinutes(5)}
                title="Thêm 5 phút"
                className="flex h-7 items-center justify-center gap-0.5 rounded-lg border border-border bg-bg px-1.5 text-[11px] font-semibold text-fg transition hover:bg-surface-2"
              >
                <Plus className="h-3 w-3" />5p
              </button>

              <button
                type="button"
                onClick={() => (status === 'RUNNING' ? pauseFocus() : resumeFocus())}
                className="ta-btn-primary flex h-7 w-7 items-center justify-center rounded-lg"
                aria-label={status === 'RUNNING' ? 'Tạm dừng' : 'Tiếp tục'}
              >
                {status === 'RUNNING' ? <Pause className="h-3.5 w-3.5" /> : <Play className="h-3.5 w-3.5" />}
              </button>

              <button
                type="button"
                onClick={stopFocus}
                title="Dừng hẳn"
                className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-danger/10 hover:text-danger"
                aria-label="Dừng phiên tập trung"
              >
                <Square className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
