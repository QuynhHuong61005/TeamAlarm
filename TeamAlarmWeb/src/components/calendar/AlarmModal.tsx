import { useEffect, useMemo, useState } from 'react';
import {
  BellRing,
  CheckCircle2,
  Clock,
  Loader2,
  MapPin,
  Send,
  Sparkles,
  Users,
  Video,
  VolumeX,
  X,
  Zap,
} from 'lucide-react';
import { motion } from 'motion/react';
import { useAppStore } from '../../store/useAppStore';
import { wsClient, WsApiError } from '../../lib/wsClient';
import { formatDateTimeVN, formatTimeVN } from '../../lib/dateUtils';
import { playAlarmChime } from '../../lib/alarmAudio';
import { shouldPlayAlarmSound } from '../../lib/userPreferences';
import { openMeetingLinkExternal, resolveMeetingLink } from '../../lib/meetingLink';
import { createPreviewAlarmPayload } from '../../lib/alarmPreview';
import { Spatial3DCanvas } from '../three/Spatial3DCanvas';
import { UserAvatar } from '../common/UserAvatar';
import { TASK_PRIORITY_CLASSES, TASK_PRIORITY_LABELS } from '../../lib/taskUtils';
import type { AlarmRecipientItem, ReminderTriggeredPayload, TaskAlarmTriggeredPayload } from '../../types/api';

interface AlarmModalProps {
  onViewEvent: (eventId: number, occurrenceStart?: string) => void;
  onViewTask?: (taskId: number) => void;
}

const SNOOZE_OPTIONS = [5, 10, 15] as const;

function remainingPingSeconds(lastPingedAt?: string | null, nowMs = Date.now()): number {
  if (!lastPingedAt) return 0;
  const ms = new Date(lastPingedAt).getTime();
  if (Number.isNaN(ms)) return 0;
  return Math.max(0, Math.ceil(60 - (nowMs - ms) / 1000));
}

export function AlarmModal({ onViewEvent, onViewTask }: AlarmModalProps) {
  const user = useAppStore((s) => s.user);
  const theme = useAppStore((s) => s.theme);
  const preferences = useAppStore((s) => s.preferences);
  const groups = useAppStore((s) => s.groups);
  const groupOnlineIds = useAppStore((s) => s.groupOnlineIds);
  const events = useAppStore((s) => s.events);
  const activeAlarms = useAppStore((s) => s.activeAlarms);
  const alarm = useAppStore((s) => s.activeAlarm);
  const eventAlarmRosters = useAppStore((s) => s.eventAlarmRosters);
  const setActiveAlarm = useAppStore((s) => s.setActiveAlarm);
  const dismissAlarmByFiringId = useAppStore((s) => s.dismissAlarmByFiringId);
  const updateAlarmRoster = useAppStore((s) => s.updateAlarmRoster);
  const pushToast = useAppStore((s) => s.pushToast);

  const [busyAction, setBusyAction] = useState<'ACK' | number | null>(null);
  const [pingingUserId, setPingingUserId] = useState<number | null>(null);
  const [cooldowns, setCooldowns] = useState<Record<string, number>>({});
  const [nowTick, setNowTick] = useState<number>(() => Date.now());
  const [mutedForCurrent, setMutedForCurrent] = useState(false);

  const activeAlarmKey = alarm
    ? `${alarm.kind || 'EVENT'}:${alarm.firingId ?? (alarm.kind === 'TASK' ? alarm.taskId : alarm.eventId)}`
    : '';

  useEffect(() => {
    setMutedForCurrent(false);
  }, [activeAlarmKey]);

  useEffect(() => {
    const previewing = alarm != null && alarm.kind !== 'TASK' && Boolean(alarm.isPreview);
    if (!alarm || previewing || mutedForCurrent || !preferences.alarmRepeat) return;
    const isUrgent =
      alarm.triggerReason === 'PING' ||
      (alarm.kind === 'TASK' && (alarm as TaskAlarmTriggeredPayload).triggerKind === 'PING');
    if (!shouldPlayAlarmSound(preferences, isUrgent)) return;
    let count = 0;
    const timer = window.setInterval(() => {
      count += 1;
      if (count >= 10) {
        window.clearInterval(timer);
        return;
      }
      playAlarmChime(preferences.alarmSound, preferences.alarmVolume);
    }, 6000);
    return () => window.clearInterval(timer);
  }, [alarm, activeAlarmKey, mutedForCurrent, preferences]);

  useEffect(() => {
    const hasLocal = Object.values(cooldowns).some((sec) => sec > 0);
    const hasServer =
      alarm != null &&
      alarm.kind !== 'TASK' &&
      ((alarm as ReminderTriggeredPayload).teamRoster || []).some(
        (r) => remainingPingSeconds(r.lastPingedAt, Date.now()) > 0,
      );
    if (!hasLocal && !hasServer) return;
    const timer = window.setInterval(() => {
      setNowTick(Date.now());
      setCooldowns((prev) => {
        const next: Record<string, number> = {};
        let changed = false;
        for (const [k, sec] of Object.entries(prev)) {
          if (sec > 1) {
            next[k] = sec - 1;
            changed = true;
          } else {
            changed = true;
          }
        }
        return changed ? next : prev;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [cooldowns, alarm]);

  const roster: AlarmRecipientItem[] = useMemo(() => {
    if (!alarm || alarm.kind === 'TASK') return [];
    if (alarm.firingId != null && eventAlarmRosters.has(Number(alarm.firingId))) {
      return eventAlarmRosters.get(Number(alarm.firingId)) || [];
    }
    return (alarm as ReminderTriggeredPayload).teamRoster || [];
  }, [alarm, eventAlarmRosters]);

  if (!alarm) return null;

  // ==================== TASK ALARM BRANCH ====================
  if (alarm.kind === 'TASK') {
    const taskAlarm = alarm as TaskAlarmTriggeredPayload;
    const tFiringId = Number(taskAlarm.firingId);

    const handleTaskAck = async () => {
      setBusyAction('ACK');
      try {
        await wsClient.request('TASK_ALARM_ACK', { firingId: tFiringId });
        dismissAlarmByFiringId(tFiringId, 'TASK');
      } catch (err) {
        pushToast(err instanceof Error ? err.message : 'Không thể xác nhận báo thức công việc', 'error');
        dismissAlarmByFiringId(tFiringId, 'TASK');
      } finally {
        setBusyAction(null);
      }
    };

    const handleTaskSnooze = async (minutes: number) => {
      setBusyAction(minutes);
      try {
        await wsClient.request('TASK_ALARM_SNOOZE', { firingId: tFiringId, snoozeMinutes: minutes });
        dismissAlarmByFiringId(tFiringId, 'TASK');
        pushToast(`Đã hẹn báo lại công việc sau ${minutes} phút.`, 'info');
      } catch (err) {
        pushToast(err instanceof Error ? err.message : 'Không thể báo lại công việc', 'error');
      } finally {
        setBusyAction(null);
      }
    };

    const handleTaskComplete = async () => {
      setBusyAction('ACK');
      try {
        await wsClient.request('TASK_ALARM_COMPLETE', { firingId: tFiringId });
        dismissAlarmByFiringId(tFiringId, 'TASK');
        pushToast(`Đã hoàn thành "${taskAlarm.taskTitle}"!`, 'success');
      } catch (err) {
        pushToast(err instanceof Error ? err.message : 'Không thể hoàn thành công việc', 'error');
      } finally {
        setBusyAction(null);
      }
    };

    const isOverdueAlarm = taskAlarm.triggerKind === 'OVERDUE';
    const isPingAlarm = taskAlarm.triggerReason === 'PING' || taskAlarm.triggerKind === 'PING';

    return (
      <div className="fixed inset-0 z-[70] flex items-center justify-center p-4">
        <motion.div
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          className="fixed inset-0 bg-black/60 backdrop-blur-sm"
        />
        <button
          type="button"
          onClick={() => setMutedForCurrent(true)}
          className="fixed right-5 top-5 z-[80] inline-flex items-center gap-1.5 rounded-full border border-white/25 bg-black/50 px-3 py-1.5 text-xs font-semibold text-white backdrop-blur-xs transition hover:bg-black/70"
        >
          <VolumeX className="h-3.5 w-3.5" />
          {mutedForCurrent ? 'Đã tắt tiếng' : 'Tắt chuông'}
        </button>
        <motion.div
          initial={{ opacity: 0, scale: 0.92, y: 14 }}
          animate={{ opacity: 1, scale: 1, y: 0 }}
          transition={{ type: 'spring', stiffness: 360, damping: 28 }}
          role="alertdialog"
          aria-modal="true"
          className={`ta-glass-strong relative z-10 w-full max-w-md overflow-hidden rounded-3xl p-6 ${
            isOverdueAlarm || isPingAlarm
              ? 'border-rose-500/55 shadow-[0_0_50px_-12px_rgba(244,63,94,0.45)]'
              : 'border-amber-500/45 shadow-[0_0_50px_-12px_rgba(245,158,11,0.35)]'
          }`}
        >
          {activeAlarms.length > 1 && (
            <div className="mb-3 flex justify-center">
              <span className="rounded-full bg-primary/10 px-3 py-0.5 text-[11px] font-semibold text-primary">
                1 / {activeAlarms.length} báo thức đang chờ
              </span>
            </div>
          )}

          {isPingAlarm && (
            <div className="mb-3 flex items-center justify-center gap-2 rounded-xl border border-rose-500/40 bg-rose-500/12 px-3 py-2 text-xs font-semibold text-rose-700 dark:text-rose-200">
              <Zap className="h-4 w-4 shrink-0" />
              <span>{taskAlarm.pingedByFullName || 'Thành viên nhóm'} vừa thúc tiến độ công việc này!</span>
            </div>
          )}

          <div className="text-center">
            <div className="mx-auto mb-2 h-36 w-52">
              <Spatial3DCanvas
                variant="alarm"
                theme={theme}
                urgent={isOverdueAlarm || isPingAlarm}
                className="h-full w-full"
              />
            </div>
            <div
              className={`text-xs font-bold uppercase tracking-wider ${
                isOverdueAlarm ? 'text-rose-600 dark:text-rose-400' : 'text-amber-600 dark:text-amber-400'
              }`}
            >
              {isOverdueAlarm
                ? 'Công việc đã quá hạn'
                : isPingAlarm
                  ? 'Nhắc tiến độ công việc'
                  : taskAlarm.remindBeforeMinutes === 0
                    ? 'Đến hạn công việc'
                    : `Nhắc hạn trước ${taskAlarm.remindBeforeMinutes} phút`}
            </div>
            <h3 className="mt-1.5 text-xl font-bold text-fg">{taskAlarm.taskTitle}</h3>
            <div className="mt-2 flex items-center justify-center gap-2">
              <span
                className={`rounded-md border px-2 py-0.5 text-[11px] font-semibold ${TASK_PRIORITY_CLASSES[taskAlarm.priority]}`}
              >
                {TASK_PRIORITY_LABELS[taskAlarm.priority]}
              </span>
              {taskAlarm.groupName && (
                <span className="inline-flex items-center gap-1 text-xs text-muted">
                  <Users className="h-3.5 w-3.5" /> {taskAlarm.groupName}
                </span>
              )}
            </div>
          </div>

          {taskAlarm.dueAt && (
            <div className="mt-4 flex items-center justify-center gap-2 rounded-xl bg-bg p-3 text-sm text-muted">
              <Clock className="h-4 w-4 text-primary" />
              <span>Hạn chót: {formatDateTimeVN(taskAlarm.dueAt)}</span>
            </div>
          )}

          <div className="mt-4 flex flex-wrap items-center justify-center gap-2">
            <span className="text-xs font-medium text-muted">Báo lại sau:</span>
            {SNOOZE_OPTIONS.map((min) => (
              <button
                key={min}
                type="button"
                disabled={busyAction != null}
                onClick={() => handleTaskSnooze(min)}
                className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-3 py-1.5 text-xs font-semibold text-fg transition hover:border-primary/40 hover:bg-surface-2 disabled:opacity-50"
              >
                {busyAction === min && <Loader2 className="h-3 w-3 animate-spin" />}
                {min} phút
              </button>
            ))}
          </div>

          <div className="mt-5 flex flex-wrap items-center justify-center gap-2">
            <button
              type="button"
              onClick={() => {
                const tid = taskAlarm.taskId;
                dismissAlarmByFiringId(tFiringId, 'TASK');
                onViewTask?.(Number(tid));
              }}
              className="rounded-xl border border-border px-3.5 py-2 text-xs font-semibold text-fg hover:bg-surface-2"
            >
              Xem chi tiết
            </button>
            <button
              type="button"
              disabled={busyAction != null}
              onClick={handleTaskAck}
              className="rounded-xl border border-primary/40 bg-primary/10 px-3.5 py-2 text-xs font-semibold text-primary hover:bg-primary/20 disabled:opacity-60"
            >
              Đã nhận
            </button>
            <button
              type="button"
              disabled={busyAction != null}
              onClick={handleTaskComplete}
              className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-60"
            >
              {busyAction === 'ACK' && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <CheckCircle2 className="h-3.5 w-3.5" /> Hoàn thành ngay
            </button>
          </div>
        </motion.div>
      </div>
    );
  }

  // ==================== EVENT ALARM BRANCH ====================
  const eventAlarm = alarm as ReminderTriggeredPayload;
  const isPreview = Boolean(eventAlarm.isPreview);
  const isUrgentEvent = eventAlarm.triggerReason === 'PING';
  const isGroup = eventAlarm.groupId != null;
  const firingId = eventAlarm.firingId != null ? Number(eventAlarm.firingId) : null;
  const occEndIso = eventAlarm.occurrenceEnd || eventAlarm.eventEndTime;
  const canSnooze =
    isPreview ||
    (firingId != null && occEndIso != null && new Date(occEndIso).getTime() > Date.now());

  const groupSummary = isGroup && !isPreview ? groups.get(Number(eventAlarm.groupId)) : undefined;
  const cachedEvent = !isPreview ? events.get(String(eventAlarm.eventId)) : undefined;
  const meetingLink = resolveMeetingLink(
    eventAlarm.eventMeetingUrl || cachedEvent?.meetingUrl,
    eventAlarm.eventLocation || cachedEvent?.location,
  );
  const creatorId =
    eventAlarm.eventCreatedBy != null ? Number(eventAlarm.eventCreatedBy) : cachedEvent?.createdBy ?? null;
  const canPing =
    isPreview ||
    (isGroup &&
      firingId != null &&
      user != null &&
      (groupSummary?.currentUserRole === 'OWNER' ||
        groupSummary?.currentUserRole === 'ADMIN' ||
        (creatorId != null && Number(creatorId) === Number(user.id))));
  const onlineSet = isGroup && !isPreview ? groupOnlineIds.get(Number(eventAlarm.groupId)) : undefined;

  const activeRoster = roster.filter((r) => r.state !== 'SUPERSEDED');
  const ackedCount = activeRoster.filter((r) => r.state === 'ACKED').length;
  const snoozedCount = activeRoster.filter((r) => r.state === 'SNOOZED').length;
  const pendingCount = activeRoster.filter((r) => r.state === 'PENDING').length;

  const handleJoinMeetingAndAck = async () => {
    if (!meetingLink) return;
    if (isPreview) {
      setActiveAlarm(null);
      pushToast(`(Xem thử) Sẽ mở phòng ${meetingLink.label} và tự động báo Đã sẵn sàng.`, 'info');
      return;
    }
    openMeetingLinkExternal(meetingLink.url);
    if (firingId == null) {
      setActiveAlarm(null);
      return;
    }
    setBusyAction('ACK');
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_ACK', {
        firingId,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        updateAlarmRoster(firingId, resp.data.teamRoster);
      }
      dismissAlarmByFiringId(firingId);
    } catch {
      pushToast(
        'Đã mở phòng họp, nhưng chưa đồng bộ được trạng thái Sẵn sàng. Vui lòng thử lại nếu cần.',
        'warning',
      );
    } finally {
      setBusyAction(null);
    }
  };

  const handleAck = async () => {
    if (isPreview) {
      setActiveAlarm(null);
      pushToast('Đã đóng bản xem thử Báo thức 3D.', 'info');
      return;
    }
    if (firingId == null) {
      setActiveAlarm(null);
      return;
    }
    setBusyAction('ACK');
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_ACK', {
        firingId,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        updateAlarmRoster(firingId, resp.data.teamRoster);
      }
      dismissAlarmByFiringId(firingId);
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xác nhận báo thức', 'error');
      if (
        err instanceof WsApiError &&
        (err.code === 'VALIDATION_ERROR' || err.code === 'NOT_FOUND' || err.code === 'FORBIDDEN')
      ) {
        dismissAlarmByFiringId(firingId);
      }
    } finally {
      setBusyAction(null);
    }
  };

  const handleSnooze = async (minutes: number) => {
    if (isPreview) {
      setActiveAlarm(null);
      pushToast(`(Xem thử) Đã mô phỏng hẹn báo lại sau ${minutes} phút.`, 'info');
      return;
    }
    if (firingId == null) return;
    setBusyAction(minutes);
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_SNOOZE', {
        firingId,
        snoozeMinutes: minutes,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        updateAlarmRoster(firingId, resp.data.teamRoster);
      }
      dismissAlarmByFiringId(firingId);
      pushToast(`Đã hẹn báo lại sau ${minutes} phút.`, 'info');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể hẹn báo lại', 'error');
    } finally {
      setBusyAction(null);
    }
  };

  const handlePing = async (targetUserId: number, fullName: string) => {
    if (isPreview) {
      setCooldowns((prev) => ({ ...prev, [`-1:${targetUserId}`]: 60 }));
      setNowTick(Date.now());
      pushToast(`(Xem thử) Đã mô phỏng nhắc khẩn tới ${fullName}.`, 'success');
      return;
    }
    if (firingId == null) return;
    setPingingUserId(targetUserId);
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_PING', {
        firingId,
        targetUserId,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        updateAlarmRoster(firingId, resp.data.teamRoster);
      }
      setCooldowns((prev) => ({ ...prev, [`${firingId}:${targetUserId}`]: 60 }));
      setNowTick(Date.now());
      pushToast(`Đã gửi nhắc khẩn tới ${fullName}.`, 'success');
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'RATE_LIMITED') {
        const retry = Number(err.details?.retryAfterSeconds || 60);
        setCooldowns((prev) => ({ ...prev, [`${firingId}:${targetUserId}`]: retry }));
      }
      pushToast(err instanceof Error ? err.message : 'Không thể gửi nhắc lại', 'warning');
    } finally {
      setPingingUserId(null);
    }
  };

  return (
    <div className="fixed inset-0 z-[70] flex items-center justify-center p-4">
      <motion.div
        initial={{ opacity: 0 }}
        animate={{ opacity: 1 }}
        onClick={isPreview ? () => setActiveAlarm(null) : undefined}
        className="fixed inset-0 bg-black/60 backdrop-blur-sm"
      />
      {!isPreview && (
        <button
          type="button"
          onClick={() => setMutedForCurrent(true)}
          className="fixed right-5 top-5 z-[80] inline-flex items-center gap-1.5 rounded-full border border-white/25 bg-black/50 px-3 py-1.5 text-xs font-semibold text-white backdrop-blur-xs transition hover:bg-black/70"
        >
          <VolumeX className="h-3.5 w-3.5" />
          {mutedForCurrent ? 'Đã tắt tiếng' : 'Tắt chuông'}
        </button>
      )}
      <motion.div
        initial={{ opacity: 0, scale: 0.92, y: 14 }}
        animate={{ opacity: 1, scale: 1, y: 0 }}
        transition={{ type: 'spring', stiffness: 360, damping: 28 }}
        role="alertdialog"
        aria-modal="true"
        className={`ta-glass-strong relative z-10 flex max-h-[92vh] w-full max-w-lg flex-col overflow-hidden rounded-3xl ${
          isUrgentEvent
            ? 'border-rose-500/55 shadow-[0_0_54px_-12px_rgba(244,63,94,0.48)]'
            : 'border-primary/45 shadow-[0_0_54px_-12px_rgba(59,130,246,0.42)]'
        }`}
      >
        <div className="overflow-y-auto p-5">
          {isPreview && (
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-primary/25 bg-primary/8 px-3 py-2">
              <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-primary">
                <Sparkles className="h-3.5 w-3.5" /> Chế độ xem thử 3D
              </span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setActiveAlarm(createPreviewAlarmPayload('SCHEDULED', user))}
                  className={`rounded-lg px-2.5 py-1 text-[11px] font-semibold transition ${
                    !isUrgentEvent
                      ? 'bg-primary text-white shadow-xs'
                      : 'bg-surface/80 text-muted hover:text-fg'
                  }`}
                >
                  Nhắc lịch thường
                </button>
                <button
                  type="button"
                  onClick={() => setActiveAlarm(createPreviewAlarmPayload('PING', user))}
                  className={`rounded-lg px-2.5 py-1 text-[11px] font-semibold transition ${
                    isUrgentEvent
                      ? 'bg-rose-600 text-white shadow-xs'
                      : 'bg-surface/80 text-muted hover:text-fg'
                  }`}
                >
                  Ping khẩn 3D
                </button>
                <button
                  type="button"
                  onClick={() => setActiveAlarm(null)}
                  className="flex h-6 w-6 items-center justify-center rounded-lg text-muted hover:bg-surface hover:text-fg"
                  aria-label="Đóng xem thử"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
            </div>
          )}

          {activeAlarms.length > 1 && (
            <div className="mb-3 flex justify-center">
              <span className="rounded-full bg-primary/10 px-3 py-0.5 text-[11px] font-semibold text-primary">
                1 / {activeAlarms.length} báo thức đang chờ
              </span>
            </div>
          )}

          {eventAlarm.triggerReason === 'PING' && (
            <div className="mb-3 flex items-center justify-center gap-2 rounded-xl border border-rose-500/40 bg-rose-500/12 px-3 py-2 text-xs font-semibold text-rose-700 dark:text-rose-200">
              <Zap className="h-4 w-4 shrink-0" />
              <span>
                {eventAlarm.pingedByFullName || 'Người chủ trì'} vừa gọi nhắc bạn vào sự kiện này!
              </span>
            </div>
          )}
          {eventAlarm.triggerReason === 'SNOOZE' && (
            <div className="mb-3 flex items-center justify-center gap-2 rounded-xl border border-amber-500/40 bg-amber-500/12 px-3 py-2 text-xs font-semibold text-amber-800 dark:text-amber-200">
              <Clock className="h-4 w-4 shrink-0" />
              <span>Báo lại theo lịch hẹn Snooze của bạn</span>
            </div>
          )}
          {eventAlarm.triggerReason === 'CATCH_UP' && (
            <div className="mb-3 flex items-center justify-center gap-2 rounded-xl border border-primary/35 bg-primary/10 px-3 py-2 text-xs font-semibold text-primary">
              <BellRing className="h-4 w-4 shrink-0" />
              <span>Báo thức nổ trong lúc bạn đang ngoại tuyến</span>
            </div>
          )}

          <div className="text-center">
            <div className="mx-auto mb-1 h-32 w-48">
              <Spatial3DCanvas
                variant="alarm"
                theme={theme}
                urgent={isUrgentEvent}
                className="h-full w-full"
              />
            </div>
            <div
              className={`text-xs font-bold uppercase tracking-wider ${
                isUrgentEvent ? 'text-rose-600 dark:text-rose-400' : 'text-primary'
              }`}
            >
              {eventAlarm.remindBeforeMinutes === 0
                ? 'Đến giờ bắt đầu sự kiện'
                : `Nhắc nhở trước ${eventAlarm.remindBeforeMinutes} phút`}
            </div>
            <h3 className="mt-1.5 text-xl font-bold text-fg">{eventAlarm.eventTitle}</h3>
          </div>

          <div className="mt-4 space-y-1.5 rounded-xl bg-bg p-3.5 text-left text-sm text-muted">
            <div className="flex items-center gap-2">
              <Clock className="h-4 w-4 shrink-0 text-primary" />
              <span>
                {formatDateTimeVN(eventAlarm.occurrenceStart || eventAlarm.eventStartTime)} –{' '}
                {formatTimeVN(eventAlarm.occurrenceEnd || eventAlarm.eventEndTime)}
              </span>
            </div>
            {eventAlarm.eventLocation && (
              <div className="flex items-center gap-2">
                <MapPin className="h-4 w-4 shrink-0 text-primary" />
                <span>{eventAlarm.eventLocation}</span>
              </div>
            )}
            {eventAlarm.groupName && (
              <div className="flex items-center gap-2">
                <Users className="h-4 w-4 shrink-0 text-primary" />
                <span>{eventAlarm.groupName}</span>
              </div>
            )}
          </div>

          {/* Live Team Readiness Roster (group events only) */}
          {isGroup && roster.length > 0 && (
            <div className="mt-4 rounded-xl border border-border bg-bg/70 p-3.5">
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-xs">
                <span className="font-semibold text-fg">Điểm danh đồng đội realtime</span>
                <span className="text-[11px] text-muted">
                  <span className="font-semibold text-emerald-600 dark:text-emerald-400">
                    {ackedCount}/{activeRoster.length} sẵn sàng
                  </span>
                  {snoozedCount > 0 ? ` • ${snoozedCount} snooze` : ''}
                  {pendingCount > 0 ? ` • ${pendingCount} chưa phản hồi` : ''}
                </span>
              </div>

              <div className="max-h-40 space-y-1.5 overflow-y-auto pr-0.5">
                {roster.map((r) => {
                  const isSelf = user != null && Number(r.userId) === Number(user.id);
                  const cdKey = firingId != null ? `${firingId}:${r.userId}` : String(r.userId);
                  const cooldownSec = Math.max(
                    cooldowns[cdKey] || 0,
                    remainingPingSeconds(r.lastPingedAt, nowTick),
                  );
                  const canPingRow =
                    canPing &&
                    !isSelf &&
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
                          name={r.fullName || r.username}
                          size="sm"
                          showOnline
                          online={onlineSet ? onlineSet.has(Number(r.userId)) : r.online}
                        />
                        <div className="min-w-0">
                          <div className="truncate font-medium text-fg">
                            {r.fullName}
                            {isSelf ? ' (Bạn)' : ''}
                          </div>
                        </div>
                      </div>

                      <div className="flex shrink-0 items-center gap-2">
                        {r.state === 'ACKED' && (
                          <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:text-emerald-300">
                            <CheckCircle2 className="h-3 w-3" /> Đã sẵn sàng
                          </span>
                        )}
                        {r.state === 'SNOOZED' && (
                          <span className="rounded-full bg-amber-500/15 px-2 py-0.5 text-[10px] font-semibold text-amber-800 dark:text-amber-300">
                            Snooze{r.snoozeUntil ? ` tới ${formatTimeVN(r.snoozeUntil)}` : ''}
                          </span>
                        )}
                        {r.state === 'PENDING' && (
                          <span className="rounded-full bg-slate-500/15 px-2 py-0.5 text-[10px] font-semibold text-slate-600 dark:text-slate-300">
                            Chưa phản hồi
                          </span>
                        )}
                        {r.state === 'SUPERSEDED' && (
                          <span className="rounded-full bg-muted/15 px-2 py-0.5 text-[10px] font-medium text-muted">
                            Đã bỏ qua
                          </span>
                        )}

                        {canPingRow && (
                          <button
                            type="button"
                            disabled={cooldownSec > 0 || pingingUserId === r.userId}
                            onClick={() => handlePing(r.userId, r.fullName)}
                            className="inline-flex items-center gap-1 rounded-lg border border-primary/35 bg-primary/10 px-2 py-0.5 text-[10px] font-semibold text-primary transition hover:bg-primary hover:text-white disabled:opacity-55"
                          >
                            {pingingUserId === r.userId ? (
                              <Loader2 className="h-2.5 w-2.5 animate-spin" />
                            ) : (
                              <Send className="h-2.5 w-2.5" />
                            )}
                            {cooldownSec > 0 ? `${cooldownSec}s` : 'Nhắc lại'}
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          )}

          {/* Snooze buttons */}
          {canSnooze && (
            <div className="mt-4 flex flex-wrap items-center justify-center gap-2">
              <span className="text-xs font-medium text-muted">Báo lại sau:</span>
              {SNOOZE_OPTIONS.map((min) => (
                <button
                  key={min}
                  type="button"
                  disabled={busyAction != null}
                  onClick={() => handleSnooze(min)}
                  className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-3 py-1.5 text-xs font-semibold text-fg transition hover:border-primary/40 hover:bg-surface-2 disabled:opacity-50"
                >
                  {busyAction === min && <Loader2 className="h-3 w-3 animate-spin" />}
                  {min} phút
                </button>
              ))}
            </div>
          )}

          <div className="mt-5 flex flex-wrap items-center justify-center gap-2.5">
            {meetingLink && (
              <button
                type="button"
                disabled={busyAction != null}
                onClick={handleJoinMeetingAndAck}
                className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-5 py-2.5 text-sm font-semibold text-white shadow-sm transition hover:bg-emerald-700 disabled:opacity-60"
              >
                <Video className="h-4 w-4" />
                Vào họp ngay · {meetingLink.label}
              </button>
            )}
            <button
              type="button"
              onClick={() => {
                if (isPreview) {
                  setActiveAlarm(null);
                  pushToast('(Xem thử) Sẽ mở chi tiết sự kiện.', 'info');
                  return;
                }
                const id = eventAlarm.eventId;
                const occStart = eventAlarm.occurrenceStart || eventAlarm.eventStartTime;
                setActiveAlarm(null);
                onViewEvent(Number(id), occStart);
              }}
              className="rounded-xl border border-border px-4 py-2 text-sm font-medium text-fg transition hover:bg-surface-2"
            >
              Xem chi tiết
            </button>
            <button
              type="button"
              disabled={busyAction != null}
              onClick={handleAck}
              className={`inline-flex items-center gap-1.5 rounded-xl px-5 py-2 text-sm font-semibold transition disabled:opacity-60 ${
                meetingLink
                  ? 'border border-primary/40 bg-primary/10 text-primary hover:bg-primary/20'
                  : 'ta-btn-primary'
              }`}
            >
              {busyAction === 'ACK' && <Loader2 className="h-4 w-4 animate-spin" />}
              {isGroup ? 'Đã sẵn sàng' : 'Tắt chuông & Xác nhận'}
            </button>
          </div>
        </div>
      </motion.div>
    </div>
  );
}
