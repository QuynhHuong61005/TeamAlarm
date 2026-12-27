import { useEffect, useState } from 'react';
import {
  BellOff,
  BellRing,
  Calendar,
  CheckCircle2,
  CheckSquare,
  Coffee,
  Loader2,
  Minimize2,
  Pause,
  Play,
  Plus,
  Square,
  X,
} from 'lucide-react';
import { AnimatePresence, motion } from 'motion/react';
import { useFocusStore } from '../../store/useFocusStore';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { formatCountdownClock } from '../../lib/upNext';
import { Spatial3DCanvas } from '../three/Spatial3DCanvas';
import { CelebrationBurst } from '../motion/MotionPrimitives';
import type { TaskItem } from '../../types/api';

export function FocusZenModal() {
  const status = useFocusStore((s) => s.status);
  const zenOpen = useFocusStore((s) => s.zenOpen);
  const durationSeconds = useFocusStore((s) => s.durationSeconds);
  const remainingSeconds = useFocusStore((s) => s.remainingSeconds);
  const title = useFocusStore((s) => s.title);
  const linkedEventId = useFocusStore((s) => s.linkedEventId);
  const linkedTaskId = useFocusStore((s) => s.linkedTaskId);
  const quietToasts = useFocusStore((s) => s.quietToasts);
  const isBreak = useFocusStore((s) => s.isBreak);
  const setZenOpen = useFocusStore((s) => s.setZenOpen);
  const pauseFocus = useFocusStore((s) => s.pauseFocus);
  const resumeFocus = useFocusStore((s) => s.resumeFocus);
  const extendMinutes = useFocusStore((s) => s.extendMinutes);
  const stopFocus = useFocusStore((s) => s.stopFocus);
  const dismissCompleted = useFocusStore((s) => s.dismissCompleted);
  const toggleQuietToasts = useFocusStore((s) => s.toggleQuietToasts);
  const startFocus = useFocusStore((s) => s.startFocus);

  const theme = useAppStore((s) => s.theme);
  const tasks = useAppStore((s) => s.tasks);
  const upsertTask = useAppStore((s) => s.upsertTask);
  const pushToast = useAppStore((s) => s.pushToast);

  const [completingTask, setCompletingTask] = useState(false);
  const [celebrationKey, setCelebrationKey] = useState(0);

  const visible = zenOpen && status !== 'IDLE';

  useEffect(() => {
    if (!visible) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setZenOpen(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [visible, setZenOpen]);

  useEffect(() => {
    if (visible && status === 'COMPLETED') {
      setCelebrationKey((k) => k + 1);
    }
  }, [visible, status]);

  const progress =
    durationSeconds > 0
      ? Math.max(0, Math.min(1, (durationSeconds - remainingSeconds) / durationSeconds))
      : 1;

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
      if (resp.data.task) upsertTask(resp.data.task);
      setCelebrationKey((k) => k + 1);
      pushToast(`Đã hoàn thành công việc "${linkedTask.title}"!`, 'success');
      dismissCompleted();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể đánh dấu hoàn thành task', 'error');
    } finally {
      setCompletingTask(false);
    }
  };

  return (
    <>
      <CelebrationBurst triggerKey={celebrationKey} />
      <AnimatePresence>
        {visible && (
          <motion.div
            key="focus-zen-overlay"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.22 }}
            role="dialog"
            aria-modal="true"
            aria-label="Chế độ Focus Zen 3D"
            className="ta-mesh-hero fixed inset-0 z-[65] flex flex-col justify-between p-5 text-fg sm:p-8"
          >
            {/* Subtle top bar */}
            <div className="mx-auto flex w-full max-w-5xl items-center justify-between gap-3">
              <div className="flex min-w-0 items-center gap-2">
                <span
                  className={`inline-flex shrink-0 items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold ${
                    status === 'COMPLETED' || isBreak
                      ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                      : status === 'PAUSED'
                        ? 'bg-amber-500/15 text-amber-800 dark:text-amber-300'
                        : 'bg-primary/12 text-primary'
                  }`}
                >
                  <span
                    className={`h-2 w-2 rounded-full ${
                      status === 'COMPLETED' || isBreak
                        ? 'bg-emerald-500'
                        : status === 'PAUSED'
                          ? 'bg-amber-500'
                          : 'animate-pulse bg-primary'
                    }`}
                  />
                  {status === 'COMPLETED'
                    ? isBreak
                      ? 'Hết giờ nghỉ ngắn'
                      : 'Hoàn thành phiên tập trung'
                    : status === 'PAUSED'
                      ? 'Đang tạm dừng'
                      : isBreak
                        ? 'Nghỉ giải lao'
                        : 'Focus Zen 3D'}
                </span>

                {linkedEventId != null && (
                  <span className="ta-glass hidden items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium text-muted sm:inline-flex">
                    <Calendar className="h-3 w-3 text-primary" /> Gắn với lịch hẹn
                  </span>
                )}
                {linkedTask != null && (
                  <span className="ta-glass hidden items-center gap-1 truncate rounded-full px-2.5 py-1 text-[11px] font-medium text-muted sm:inline-flex">
                    <CheckSquare className="h-3 w-3 text-emerald-500" />
                    <span className="max-w-48 truncate">{linkedTask.title}</span>
                  </span>
                )}
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setZenOpen(false)}
                  className="ta-glass inline-flex items-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold text-fg transition hover:bg-surface"
                  title="Thu nhỏ về thanh nổi"
                >
                  <Minimize2 className="h-4 w-4" />
                  <span className="hidden sm:inline">Thu nhỏ</span>
                </button>
                <button
                  type="button"
                  onClick={() => setZenOpen(false)}
                  className="ta-glass flex h-9 w-9 items-center justify-center rounded-xl text-muted transition hover:bg-surface hover:text-fg"
                  aria-label="Đóng Focus Zen"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
            </div>

            {/* 3D Orbit Centerpiece & Countdown */}
            <motion.div
              initial={{ scale: 0.94, opacity: 0, y: 12 }}
              animate={{ scale: 1, opacity: 1, y: 0 }}
              exit={{ scale: 0.96, opacity: 0 }}
              transition={{ duration: 0.3, ease: [0.16, 1, 0.3, 1] }}
              className="mx-auto flex w-full max-w-2xl flex-col items-center text-center"
            >
              <div className="relative h-64 w-64 sm:h-80 sm:w-80">
                <Spatial3DCanvas
                  variant="focus"
                  theme={theme}
                  progress={progress}
                  status={status}
                  isBreak={isBreak}
                  className="h-full w-full"
                />
              </div>

              <div className="ta-tabular -mt-2 text-6xl font-bold tracking-tight text-fg sm:text-7xl">
                {formatCountdownClock(remainingSeconds * 1000)}
              </div>
              <h2 className="mt-2 max-w-lg truncate text-lg font-semibold text-fg sm:text-xl">
                {title}
              </h2>
              <p className="mt-1 text-xs text-muted">
                {quietToasts
                  ? 'Thông báo thường đang tạm ẩn · Báo thức họp thật vẫn luôn nổ ưu tiên cao nhất.'
                  : 'Đang hiển thị mọi thông báo toast · Nhấn biểu tượng chuông để bật chế độ yên lặng.'}
              </p>
            </motion.div>

            {/* Bottom Glass Control Bar */}
            <div className="mx-auto flex w-full max-w-xl flex-wrap items-center justify-center gap-2.5">
              {status === 'COMPLETED' ? (
                <div className="ta-glass-strong flex flex-wrap items-center justify-center gap-2.5 rounded-2xl p-2.5">
                  {!isBreak && canCompleteTask && (
                    <button
                      type="button"
                      disabled={completingTask}
                      onClick={handleCompleteLinkedTask}
                      className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-emerald-700 disabled:opacity-60"
                    >
                      {completingTask ? (
                        <Loader2 className="h-4 w-4 animate-spin" />
                      ) : (
                        <CheckCircle2 className="h-4 w-4" />
                      )}
                      Hoàn thành Task
                    </button>
                  )}
                  {!isBreak && (
                    <button
                      type="button"
                      onClick={() =>
                        startFocus({
                          durationMinutes: 5,
                          title: 'Nghỉ ngắn 5 phút',
                          isBreak: true,
                        })
                      }
                      className="ta-btn-primary inline-flex items-center gap-1.5 rounded-xl px-4 py-2.5 text-sm font-semibold"
                    >
                      <Coffee className="h-4 w-4" />
                      Nghỉ ngắn 5p
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={dismissCompleted}
                    className="rounded-xl border border-border bg-bg/80 px-4 py-2.5 text-sm font-semibold text-fg transition hover:bg-surface-2"
                  >
                    Kết thúc
                  </button>
                </div>
              ) : (
                <div className="ta-glass-strong flex flex-wrap items-center justify-center gap-2 rounded-2xl p-2.5">
                  <button
                    type="button"
                    onClick={toggleQuietToasts}
                    className={`flex h-10 w-10 items-center justify-center rounded-xl border transition ${
                      quietToasts
                        ? 'border-violet-500/35 bg-violet-500/12 text-violet-700 dark:text-violet-300'
                        : 'border-border bg-bg/80 text-muted hover:text-fg'
                    }`}
                    title={quietToasts ? 'Đang ẩn toast thường' : 'Đang hiện mọi toast'}
                    aria-label="Bật/tắt ẩn thông báo phụ"
                  >
                    {quietToasts ? <BellOff className="h-4 w-4" /> : <BellRing className="h-4 w-4" />}
                  </button>

                  <button
                    type="button"
                    onClick={() => extendMinutes(5)}
                    className="inline-flex h-10 items-center gap-1 rounded-xl border border-border bg-bg/80 px-3.5 text-xs font-semibold text-fg transition hover:bg-surface-2"
                  >
                    <Plus className="h-3.5 w-3.5" /> 5 phút
                  </button>

                  <button
                    type="button"
                    onClick={() => (status === 'RUNNING' ? pauseFocus() : resumeFocus())}
                    className="ta-btn-primary inline-flex h-10 items-center gap-1.5 rounded-xl px-5 text-sm font-semibold"
                  >
                    {status === 'RUNNING' ? (
                      <>
                        <Pause className="h-4 w-4" /> Tạm dừng
                      </>
                    ) : (
                      <>
                        <Play className="h-4 w-4" /> Tiếp tục
                      </>
                    )}
                  </button>

                  {canCompleteTask && (
                    <button
                      type="button"
                      disabled={completingTask}
                      onClick={handleCompleteLinkedTask}
                      className="inline-flex h-10 items-center gap-1.5 rounded-xl bg-emerald-600 px-3.5 text-xs font-semibold text-white transition hover:bg-emerald-700 disabled:opacity-60"
                    >
                      <CheckCircle2 className="h-4 w-4" />
                      Xong Task
                    </button>
                  )}

                  <button
                    type="button"
                    onClick={stopFocus}
                    className="flex h-10 w-10 items-center justify-center rounded-xl border border-border bg-bg/80 text-muted transition hover:border-danger/35 hover:bg-danger/10 hover:text-danger"
                    title="Dừng hẳn"
                    aria-label="Dừng phiên tập trung"
                  >
                    <Square className="h-4 w-4" />
                  </button>
                </div>
              )}
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </>
  );
}
