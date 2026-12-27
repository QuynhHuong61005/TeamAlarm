import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowRight,
  CalendarDays,
  Check,
  CheckCircle2,
  Clock,
  ListChecks,
  MapPin,
  Maximize2,
  Plus,
  Sparkles,
  Timer,
  Users,
  Video,
} from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { computeEventFocusMinutes, useFocusStore } from '../store/useFocusStore';
import { CelebrationBurst, PageTransition, TiltCard } from '../components/motion/MotionPrimitives';
import { Spatial3DCanvas } from '../components/three/Spatial3DCanvas';
import { openMeetingLinkExternal, resolveMeetingLink } from '../lib/meetingLink';
import { formatCountdownClock, formatCountdownShort, selectUpNextEvent } from '../lib/upNext';
import {
  TASK_PRIORITY_CLASSES,
  TASK_PRIORITY_LABELS,
  canUpdateTaskStatus,
  getLocalTodayBounds,
  isTaskOverdue,
} from '../lib/taskUtils';
import { formatTimeVN, isSameDay } from '../lib/dateUtils';
import { wsClient } from '../lib/wsClient';
import type { CalendarEvent, TaskItem } from '../types/api';

interface TodayPageProps {
  onCreateEvent: (start?: Date, end?: Date) => void;
  onOpenAiQuick: () => void;
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onOpenTask: (task: TaskItem) => void;
}

function getGreeting(hour: number): string {
  if (hour < 12) return 'Chào buổi sáng';
  if (hour < 18) return 'Chào buổi chiều';
  return 'Chào buổi tối';
}

function formatVietnameseFullDate(d: Date): string {
  const weekdays = [
    'Chủ nhật',
    'Thứ hai',
    'Thứ ba',
    'Thứ tư',
    'Thứ năm',
    'Thứ sáu',
    'Thứ bảy',
  ];
  return `${weekdays[d.getDay()]}, ${d.getDate()} tháng ${d.getMonth() + 1}, ${d.getFullYear()}`;
}

export function TodayPage({
  onCreateEvent,
  onOpenAiQuick,
  onOpenEvent,
  onOpenTask,
}: TodayPageProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const appConfig = useAppStore((s) => s.appConfig);
  const upcomingEvents = useAppStore((s) => s.upcomingEvents);
  const tasksMap = useAppStore((s) => s.tasks);
  const showPersonal = useAppStore((s) => s.showPersonal);
  const hiddenGroupIds = useAppStore((s) => s.hiddenGroupIds);
  const unvotedOpenPollCount = useAppStore((s) => s.unvotedOpenPollCount);
  const upsertTask = useAppStore((s) => s.upsertTask);
  const pushToast = useAppStore((s) => s.pushToast);

  const focusStatus = useFocusStore((s) => s.status);
  const focusDuration = useFocusStore((s) => s.durationSeconds);
  const focusRemaining = useFocusStore((s) => s.remainingSeconds);
  const focusTitle = useFocusStore((s) => s.title);
  const focusIsBreak = useFocusStore((s) => s.isBreak);
  const startFocus = useFocusStore((s) => s.startFocus);
  const setZenOpen = useFocusStore((s) => s.setZenOpen);
  const theme = useAppStore((s) => s.theme);

  const [nowMs, setNowMs] = useState(() => Date.now());
  const [taskScope, setTaskScope] = useState<'MY' | 'GROUP'>('MY');
  const [celebrationKey, setCelebrationKey] = useState(0);

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);

  const now = useMemo(() => new Date(nowMs), [nowMs]);

  const visibleUpcoming = useMemo(() => {
    const list: CalendarEvent[] = [];
    for (const ev of upcomingEvents.values()) {
      if (ev.status === 'CANCELLED') continue;
      if (ev.groupId == null) {
        if (!showPersonal) continue;
      } else if (hiddenGroupIds.has(Number(ev.groupId))) {
        continue;
      }
      list.push(ev);
    }
    return list;
  }, [upcomingEvents, showPersonal, hiddenGroupIds]);

  const upNext = useMemo(() => selectUpNextEvent(visibleUpcoming, now), [visibleUpcoming, now]);

  const todayTimeline = useMemo(() => {
    return visibleUpcoming
      .filter((ev) => isSameDay(new Date(ev.startTime), now) || isSameDay(new Date(ev.endTime), now))
      .sort((a, b) => new Date(a.startTime).getTime() - new Date(b.startTime).getTime());
  }, [visibleUpcoming, now]);

  const { overdueTasks, todayTasks } = useMemo(() => {
    const { start, end } = getLocalTodayBounds();
    const startMs = start.getTime();
    const endMs = end.getTime();
    const overdue: TaskItem[] = [];
    const dueToday: TaskItem[] = [];

    for (const t of tasksMap.values()) {
      if (t.status === 'DONE' || t.status === 'CANCELLED') continue;
      if (taskScope === 'MY') {
        if (!user || Number(t.assigneeId) !== Number(user.id)) continue;
      }
      if (!t.dueAt) continue;
      const dueMs = new Date(t.dueAt).getTime();
      if (Number.isNaN(dueMs)) continue;
      if (isTaskOverdue(t, nowMs)) {
        overdue.push(t);
      } else if (dueMs >= startMs && dueMs <= endMs) {
        dueToday.push(t);
      }
    }

    const byDue = (a: TaskItem, b: TaskItem) =>
      new Date(a.dueAt!).getTime() - new Date(b.dueAt!).getTime();
    overdue.sort(byDue);
    dueToday.sort(byDue);
    return { overdueTasks: overdue, todayTasks: dueToday };
  }, [tasksMap, taskScope, user, nowMs]);

  const handleToggleTaskDone = async (task: TaskItem) => {
    if (!canUpdateTaskStatus(task, user, groups, 'DONE')) {
      pushToast('Bạn không có quyền hoàn thành công việc này.', 'warning');
      return;
    }
    const prev = task;
    upsertTask({ ...task, status: 'DONE' });
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: task.id,
        expectedVersion: task.version,
        status: 'DONE',
      });
      if (resp.data.task) upsertTask(resp.data.task);
      setCelebrationKey((k) => k + 1);
      pushToast(`Đã hoàn thành "${task.title}"`, 'success');
    } catch (err) {
      upsertTask(prev);
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật công việc', 'error');
    }
  };

  return (
    <div className="ta-mesh-subtle flex-1 overflow-y-auto overflow-x-hidden px-4 py-5 sm:px-6 lg:px-8">
      <CelebrationBurst triggerKey={celebrationKey} />
      <PageTransition className="mx-auto w-full min-w-0 max-w-6xl space-y-6">
        {/* Header */}
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div>
            <p className="text-xs font-medium uppercase tracking-wider text-muted">
              {formatVietnameseFullDate(now)}
            </p>
            <h1 className="mt-1 text-2xl font-bold tracking-tight text-fg sm:text-3xl">
              {getGreeting(now.getHours())}, {user?.fullName || user?.username}
            </h1>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => onCreateEvent()}
              className="ta-btn-primary inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold"
            >
              <Plus className="h-3.5 w-3.5" />
              Tạo lịch
            </button>
            {appConfig.aiEnabled && (
              <button
                type="button"
                onClick={onOpenAiQuick}
                className="inline-flex items-center gap-1.5 rounded-xl border border-primary/30 bg-primary/8 px-3.5 py-2 text-xs font-semibold text-primary transition hover:bg-primary/15"
              >
                <Sparkles className="h-3.5 w-3.5" />
                Tạo nhanh AI
              </button>
            )}
            <Link
              to="/app/calendar"
              className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-3.5 py-2 text-xs font-semibold text-fg transition hover:bg-surface-2"
            >
              <CalendarDays className="h-3.5 w-3.5 text-muted" />
              Xem lịch tuần
            </Link>
          </div>
        </div>

        {/* Main 2-column Cockpit */}
        <div className="grid min-w-0 gap-6 lg:grid-cols-12">
          {/* Left primary column */}
          <div className="min-w-0 space-y-6 lg:col-span-7">
            {/* Up Next Hero Spotlight */}
            <TiltCard
              maxTilt={3}
              glowColor={upNext?.event.color || '#3b82f6'}
              className="rounded-3xl"
            >
              <section
                className="ta-card-elevated overflow-hidden rounded-3xl"
                style={
                  upNext
                    ? {
                        backgroundImage: `radial-gradient(85% 95% at 100% 0%, color-mix(in srgb, ${upNext.event.color || '#2563EB'} 14%, transparent), transparent 68%)`,
                      }
                    : undefined
                }
              >
              {upNext ? (
                (() => {
                  const ev = upNext.event;
                  const isLive = upNext.status === 'LIVE';
                  const isImminent = upNext.status === 'IMMINENT';
                  const link = upNext.meetingLink;
                  return (
                    <div
                      className="p-5 sm:p-6"
                      style={{
                        borderLeft: `4px solid ${ev.color || '#2563EB'}`,
                      }}
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span
                          className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[11px] font-semibold ${
                            isLive
                              ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                              : isImminent
                                ? 'bg-amber-500/15 text-amber-800 dark:text-amber-300'
                                : 'bg-primary/10 text-primary'
                          }`}
                        >
                          <span
                            className={`h-2 w-2 rounded-full ${
                              isLive
                                ? 'bg-emerald-500 animate-pulse'
                                : isImminent
                                  ? 'bg-amber-500 animate-pulse'
                                  : 'bg-primary'
                            }`}
                          />
                          {isLive ? 'Đang diễn ra' : isImminent ? 'Sắp bắt đầu' : 'Sự kiện tiếp theo'}
                        </span>

                        <span className="ta-tabular rounded-lg bg-surface-2 px-2.5 py-1 text-xs font-bold text-fg">
                          {isLive
                            ? `Còn ${formatCountdownClock(upNext.remainingMs)}`
                            : `Còn ${formatCountdownClock(upNext.remainingMs)}`}
                        </span>
                      </div>

                      <h2 className="mt-3 text-xl font-bold tracking-tight text-fg sm:text-2xl">
                        {ev.title}
                      </h2>

                      <div className="mt-2.5 flex flex-wrap items-center gap-x-4 gap-y-1.5 text-xs text-muted">
                        <span className="ta-tabular inline-flex items-center gap-1.5 font-medium text-fg">
                          <Clock className="h-3.5 w-3.5 text-primary" />
                          {formatTimeVN(ev.startTime)} – {formatTimeVN(ev.endTime)}
                          {!isSameDay(new Date(ev.startTime), now) ? ' (Ngày mai)' : ''}
                        </span>
                        <span className="inline-flex items-center gap-1">
                          <Users className="h-3.5 w-3.5" />
                          {ev.groupName || 'Lịch cá nhân'}
                        </span>
                        {ev.location && (
                          <span className="inline-flex items-center gap-1 truncate">
                            <MapPin className="h-3.5 w-3.5" />
                            {ev.location}
                          </span>
                        )}
                      </div>

                      <div className="mt-5 flex flex-wrap items-center gap-2">
                        {link && (
                          <button
                            type="button"
                            onClick={() => openMeetingLinkExternal(link.url)}
                            className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white shadow-xs transition hover:bg-primary-hover"
                          >
                            <Video className="h-4 w-4" />
                            Vào họp ngay · {link.label}
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() =>
                            startFocus({
                              durationMinutes: computeEventFocusMinutes(ev, now),
                              title: ev.title,
                              linkedEventId: ev.id,
                            })
                          }
                          className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg px-3.5 py-2 text-xs font-semibold text-fg transition hover:bg-surface-2"
                        >
                          <Timer className="h-3.5 w-3.5 text-primary" />
                          Bắt đầu tập trung
                        </button>
                        <button
                          type="button"
                          onClick={(e) =>
                            onOpenEvent(
                              ev.id,
                              ev.recurrenceInstanceStart || ev.startTime,
                              ev,
                              e.currentTarget.getBoundingClientRect(),
                            )
                          }
                          className="inline-flex items-center gap-1 rounded-xl px-3 py-2 text-xs font-medium text-muted transition hover:bg-surface-2 hover:text-fg"
                        >
                          Xem chi tiết
                          <ArrowRight className="h-3.5 w-3.5" />
                        </button>
                      </div>
                    </div>
                  );
                })()
              ) : (
                <div className="flex flex-col items-center justify-center px-6 py-10 text-center">
                  <span className="flex h-11 w-11 items-center justify-center rounded-2xl bg-emerald-500/12 text-emerald-600 dark:text-emerald-400">
                    <CheckCircle2 className="h-5 w-5" />
                  </span>
                  <h2 className="mt-3 text-base font-semibold text-fg">
                    Không còn lịch hẹn nào trong 24 giờ tới
                  </h2>
                  <p className="mt-1 max-w-sm text-xs text-muted">
                    Khoảng thời gian trống tuyệt vời để tập trung xử lý công việc sâu hoặc lên kế hoạch cho tuần tới.
                  </p>
                  <div className="mt-4 flex gap-2">
                    <button
                      type="button"
                      onClick={() => onCreateEvent()}
                      className="rounded-xl bg-primary px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-primary-hover"
                    >
                      Đặt lịch mới
                    </button>
                    <Link
                      to="/app/calendar"
                      className="rounded-xl border border-border bg-bg px-3.5 py-1.5 text-xs font-semibold text-fg hover:bg-surface-2"
                    >
                      Mở lịch
                    </Link>
                  </div>
                </div>
              )}
            </section>
            </TiltCard>

            {/* Today Timeline */}
            <section className="ta-card-elevated rounded-2xl p-5">
              <div className="mb-4 flex items-center justify-between">
                <h2 className="text-sm font-semibold text-fg">
                  Lịch trình hôm nay{' '}
                  <span className="ta-tabular ml-1 rounded-full bg-surface-2 px-2 py-0.5 text-xs font-medium text-muted">
                    {todayTimeline.length}
                  </span>
                </h2>
                <Link
                  to="/app/calendar"
                  className="text-xs font-medium text-primary hover:underline"
                >
                  Toàn bộ lịch →
                </Link>
              </div>

              {todayTimeline.length === 0 ? (
                <p className="rounded-xl border border-dashed border-border bg-bg/60 py-8 text-center text-xs text-muted">
                  Hôm nay chưa có sự kiện nào theo bộ lọc hiện tại.
                </p>
              ) : (
                <div className="space-y-2">
                  {todayTimeline.map((ev) => {
                    const startMs = new Date(ev.startTime).getTime();
                    const endMs = new Date(ev.endTime).getTime();
                    const isPast = endMs <= nowMs;
                    const isLive = startMs <= nowMs && endMs > nowMs;
                    const link = resolveMeetingLink(ev.meetingUrl, ev.location);

                    return (
                      <div
                        key={`${ev.id}:${ev.recurrenceInstanceStart || ev.startTime}`}
                        style={{ '--ev-color': ev.color || '#2563EB' } as React.CSSProperties}
                        className={`ta-event-soft flex items-center justify-between gap-3 rounded-xl px-3.5 py-2.5 transition ${
                          isPast ? 'opacity-55' : ''
                        } ${isLive ? 'ring-1 ring-emerald-500/50' : ''}`}
                      >
                        <button
                          type="button"
                          onClick={(e) =>
                            onOpenEvent(
                              ev.id,
                              ev.recurrenceInstanceStart || ev.startTime,
                              ev,
                              e.currentTarget.getBoundingClientRect(),
                            )
                          }
                          className="flex min-w-0 flex-1 items-center gap-3 text-left"
                        >
                          <div className="ta-tabular w-14 shrink-0 text-xs">
                            <div className="font-semibold text-fg">{formatTimeVN(ev.startTime)}</div>
                            <div className="text-[11px] text-muted">{formatTimeVN(ev.endTime)}</div>
                          </div>
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-1.5">
                              {isLive && (
                                <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-emerald-500 animate-pulse" />
                              )}
                              <span className="truncate text-sm font-semibold text-fg">
                                {ev.title}
                              </span>
                            </div>
                            <div className="mt-0.5 flex flex-wrap items-center gap-x-2 text-[11px] text-muted">
                              <span>{ev.groupName || 'Cá nhân'}</span>
                              {ev.location && <span className="truncate">• {ev.location}</span>}
                              {!isPast && !isLive && startMs - nowMs < 60 * 60_000 && (
                                <span className="ta-tabular font-semibold text-primary">
                                  • còn {formatCountdownShort(startMs - nowMs)}
                                </span>
                              )}
                            </div>
                          </div>
                        </button>

                        <div className="flex shrink-0 items-center gap-1.5">
                          {link && !isPast && (
                            <button
                              type="button"
                              onClick={() => openMeetingLinkExternal(link.url)}
                              className="inline-flex items-center gap-1 rounded-lg bg-surface px-2.5 py-1.5 text-[11px] font-semibold text-primary shadow-xs transition hover:bg-primary hover:text-white"
                              title={`Mở ${link.label}`}
                            >
                              <Video className="h-3 w-3" />
                              <span className="hidden sm:inline">{link.label}</span>
                            </button>
                          )}
                          {!isPast && (
                            <button
                              type="button"
                              onClick={() =>
                                startFocus({
                                  durationMinutes: computeEventFocusMinutes(ev, now),
                                  title: ev.title,
                                  linkedEventId: ev.id,
                                })
                              }
                              className="flex h-7 w-7 items-center justify-center rounded-lg bg-surface/80 text-muted transition hover:bg-surface hover:text-primary"
                              title="Tập trung theo lịch này"
                              aria-label="Bắt đầu tập trung"
                            >
                              <Timer className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </section>
          </div>

          {/* Right secondary column */}
          <div className="min-w-0 space-y-6 lg:col-span-5">
            {/* Focus Timer quick card */}
            <section className="ta-card-elevated rounded-2xl p-5">
              <div className="flex items-center justify-between gap-2">
                <h2 className="flex items-center gap-2 text-sm font-semibold text-fg">
                  <Timer className="h-4 w-4 text-primary" />
                  Tập trung làm việc (Focus 3D)
                </h2>
                {focusStatus === 'RUNNING' ? (
                  <span className="rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-semibold text-primary">
                    Đang chạy
                  </span>
                ) : null}
              </div>

              {focusStatus !== 'IDLE' ? (
                <div className="mt-3 flex items-center gap-3.5 rounded-2xl border border-border/70 bg-bg/75 p-3">
                  <div className="h-20 w-20 shrink-0">
                    <Spatial3DCanvas
                      variant="focus"
                      theme={theme}
                      progress={
                        focusDuration > 0
                          ? Math.max(0, Math.min(1, (focusDuration - focusRemaining) / focusDuration))
                          : 1
                      }
                      status={focusStatus}
                      isBreak={focusIsBreak}
                      className="h-full w-full"
                    />
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="ta-tabular text-2xl font-bold text-fg">
                      {formatCountdownClock(focusRemaining * 1000)}
                    </div>
                    <div className="mt-0.5 truncate text-xs text-muted">{focusTitle}</div>
                    <button
                      type="button"
                      onClick={() => setZenOpen(true)}
                      className="ta-btn-primary mt-2 inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-[11px] font-semibold"
                    >
                      <Maximize2 className="h-3 w-3" />
                      Mở Focus Zen 3D
                    </button>
                  </div>
                </div>
              ) : (
                <div className="mt-3 space-y-2.5">
                  <div className="grid grid-cols-3 gap-2">
                    {[25, 45, 60].map((min) => (
                      <button
                        key={min}
                        type="button"
                        onClick={() =>
                          startFocus({
                            durationMinutes: min,
                            title: `Tập trung ${min} phút`,
                          })
                        }
                        className="flex flex-col items-center rounded-xl border border-border bg-bg/80 py-2.5 transition hover:-translate-y-0.5 hover:border-primary/45 hover:bg-primary/5"
                      >
                        <span className="ta-tabular text-base font-bold text-fg">{min}p</span>
                        <span className="text-[10px] text-muted">Bắt đầu</span>
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={() => {
                      startFocus({ durationMinutes: 25, title: 'Phiên Focus Zen 3D' });
                      setZenOpen(true);
                    }}
                    className="ta-btn-primary flex w-full items-center justify-center gap-1.5 rounded-xl py-2 text-xs font-semibold"
                  >
                    <Maximize2 className="h-3.5 w-3.5" />
                    Mở không gian Focus Zen 3D
                  </button>
                </div>
              )}
            </section>

            {/* Unvoted Poll Alert */}
            {unvotedOpenPollCount > 0 && (
              <Link
                to="/app/polls"
                className="flex items-center justify-between gap-3 rounded-2xl border border-amber-500/35 bg-amber-500/10 p-4 transition hover:bg-amber-500/15"
              >
                <div className="flex items-center gap-3">
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-amber-500/20 text-amber-700 dark:text-amber-300">
                    <ListChecks className="h-4.5 w-4.5" />
                  </span>
                  <div>
                    <div className="text-sm font-semibold text-fg">
                      {unvotedOpenPollCount} bình chọn giờ chờ bạn
                    </div>
                    <div className="text-xs text-muted">Nhấn để chọn khung giờ họp phù hợp</div>
                  </div>
                </div>
                <ArrowRight className="h-4 w-4 shrink-0 text-amber-700 dark:text-amber-300" />
              </Link>
            )}

            {/* Tasks due today / overdue */}
            <section className="ta-card-elevated rounded-2xl p-5">
              <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
                <h2 className="text-sm font-semibold text-fg">Việc cần xử lý</h2>
                <div className="inline-flex rounded-lg border border-border bg-bg p-0.5 text-[11px] font-medium">
                  <button
                    type="button"
                    onClick={() => setTaskScope('MY')}
                    className={`rounded-md px-2 py-0.5 transition ${
                      taskScope === 'MY' ? 'bg-surface text-fg shadow-xs' : 'text-muted'
                    }`}
                  >
                    Của tôi
                  </button>
                  <button
                    type="button"
                    onClick={() => setTaskScope('GROUP')}
                    className={`rounded-md px-2 py-0.5 transition ${
                      taskScope === 'GROUP' ? 'bg-surface text-fg shadow-xs' : 'text-muted'
                    }`}
                  >
                    Cả nhóm
                  </button>
                </div>
              </div>

              {overdueTasks.length === 0 && todayTasks.length === 0 ? (
                <div className="rounded-xl border border-dashed border-border bg-bg/60 py-7 text-center text-xs text-muted">
                  Tuyệt vời! Không còn việc quá hạn hay đến hạn hôm nay.
                </div>
              ) : (
                <div className="space-y-4">
                  {overdueTasks.length > 0 && (
                    <div className="space-y-1.5">
                      <div className="text-[11px] font-semibold uppercase tracking-wider text-rose-600 dark:text-rose-400">
                        Quá hạn ({overdueTasks.length})
                      </div>
                      {overdueTasks.map((t) => (
                        <TaskCompactRow
                          key={t.id}
                          task={t}
                          overdue
                          canToggle={canUpdateTaskStatus(t, user, groups, 'DONE')}
                          onToggle={() => void handleToggleTaskDone(t)}
                          onOpen={() => onOpenTask(t)}
                          onFocus={() =>
                            startFocus({
                              durationMinutes: 25,
                              title: t.title,
                              linkedTaskId: t.id,
                            })
                          }
                        />
                      ))}
                    </div>
                  )}

                  {todayTasks.length > 0 && (
                    <div className="space-y-1.5">
                      <div className="text-[11px] font-semibold uppercase tracking-wider text-muted">
                        Đến hạn hôm nay ({todayTasks.length})
                      </div>
                      {todayTasks.map((t) => (
                        <TaskCompactRow
                          key={t.id}
                          task={t}
                          overdue={false}
                          canToggle={canUpdateTaskStatus(t, user, groups, 'DONE')}
                          onToggle={() => void handleToggleTaskDone(t)}
                          onOpen={() => onOpenTask(t)}
                          onFocus={() =>
                            startFocus({
                              durationMinutes: 25,
                              title: t.title,
                              linkedTaskId: t.id,
                            })
                          }
                        />
                      ))}
                    </div>
                  )}
                </div>
              )}

              <div className="mt-4 border-t border-border pt-3 text-right">
                <Link to="/app/tasks" className="text-xs font-medium text-primary hover:underline">
                  Quản lý toàn bộ công việc →
                </Link>
              </div>
            </section>
          </div>
        </div>
      </PageTransition>
    </div>
  );
}

function TaskCompactRow({
  task,
  overdue,
  canToggle,
  onToggle,
  onOpen,
  onFocus,
}: {
  task: TaskItem;
  overdue: boolean;
  canToggle: boolean;
  onToggle: () => void;
  onOpen: () => void;
  onFocus: () => void;
}) {
  return (
    <div
      className={`flex items-center gap-2.5 rounded-xl border px-3 py-2 transition ${
        overdue
          ? 'border-rose-500/35 bg-rose-500/[0.04]'
          : 'border-border bg-bg/70 hover:border-primary/35'
      }`}
    >
      <button
        type="button"
        disabled={!canToggle}
        onClick={onToggle}
        title="Đánh dấu hoàn thành"
        className="flex h-5 w-5 shrink-0 items-center justify-center rounded-md border border-border bg-surface text-transparent transition hover:border-primary hover:text-primary disabled:opacity-45"
      >
        <Check className="h-3.5 w-3.5" />
      </button>

      <button type="button" onClick={onOpen} className="min-w-0 flex-1 text-left">
        <div className="truncate text-sm font-medium text-fg">{task.title}</div>
        <div className="mt-0.5 flex items-center gap-2 text-[11px] text-muted">
          <span
            className={`rounded px-1.5 py-0.2 text-[10px] font-semibold ${TASK_PRIORITY_CLASSES[task.priority]}`}
          >
            {TASK_PRIORITY_LABELS[task.priority]}
          </span>
          {task.dueAt && (
            <span className={`ta-tabular ${overdue ? 'font-semibold text-rose-600 dark:text-rose-400' : ''}`}>
              {formatTimeVN(task.dueAt)}
            </span>
          )}
          {task.groupName && <span className="truncate">• {task.groupName}</span>}
        </div>
      </button>

      <button
        type="button"
        onClick={onFocus}
        title="Focus 25 phút cho công việc này"
        className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-muted transition hover:bg-surface hover:text-primary"
        aria-label="Bắt đầu tập trung cho công việc"
      >
        <Timer className="h-3.5 w-3.5" />
      </button>
    </div>
  );
}
