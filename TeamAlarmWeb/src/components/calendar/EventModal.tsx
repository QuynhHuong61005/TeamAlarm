import { type FormEvent, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Bell,
  BellRing,
  CalendarCheck,
  CalendarX2,
  Check,
  CheckCircle2,
  CheckSquare,
  HelpCircle,
  Loader2,
  Lock,
  MapPin,
  Plus,
  RefreshCw,
  Repeat,
  Send,
  Sparkles,
  Trash2,
  Users,
  X,
} from 'lucide-react';
import type {
  AiConflictItem,
  AiParseEventResponse,
  AlarmEventStatusResponse,
  AlarmFiringSummary,
  AlarmRecipientItem,
  CalendarEvent,
  ConflictCheckResponse,
  EventReminderSlot,
  RecurrenceConfig,
  RecurrenceEditScope,
  ReminderChannel,
  RsvpStatus,
  TaskItem,
} from '../../types/api';
import {
  DAY_TOKENS,
  DAY_TOKEN_LABELS,
  buildRruleFromConfig,
  defaultRecurrenceConfig,
  formatRecurrenceSummaryVN,
  parseRruleToConfig,
} from '../../lib/recurrence';
import { RecurrenceScopeModal } from './RecurrenceScopeModal';
import { FindFreeTimeModal } from './FindFreeTimeModal';
import { useAppStore } from '../../store/useAppStore';
import { wsClient, WsApiError } from '../../lib/wsClient';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import {
  buildCurrentDraftPayload,
  getBrowserTimeZone,
  mapAiDraftToFormFields,
} from '../../lib/aiDraftMapper';
import {
  EVENT_COLORS,
  RSVP_LABELS,
  canCreateInGroup,
  canEditEvent,
  canHardDeleteEvent,
} from '../../lib/permissions';
import {
  formatDateTimeVN,
  formatTimeVN,
  fromLocalInputToIsoOffset,
  toLocalInputValue,
} from '../../lib/dateUtils';

interface EventModalProps {
  open: boolean;
  mode: 'create' | 'detail';
  event: CalendarEvent | null;
  initialStart?: Date;
  initialEnd?: Date;
  initialGroupId?: number | null;
  occurrenceStart?: string | null;
  initialAiResult?: AiParseEventResponse | null;
  initialAiPrompt?: string;
  externalUpdateVersion?: number | null;
  onClose: () => void;
  onSaved: () => Promise<void>;
  onReloadEvent: (eventId: number) => Promise<CalendarEvent | null>;
  onOpenTask?: (taskId: number) => void;
}

const REMINDER_PRESETS = [0, 5, 10, 15, 30, 60, 1440];

function remainingPingSeconds(lastPingedAt?: string | null, nowMs = Date.now()): number {
  if (!lastPingedAt) return 0;
  const ms = new Date(lastPingedAt).getTime();
  if (Number.isNaN(ms)) return 0;
  return Math.max(0, Math.ceil(60 - (nowMs - ms) / 1000));
}

function formatPreset(min: number): string {
  if (min === 0) return 'Đúng giờ';
  if (min >= 1440) return `${min / 1440} ngày trước`;
  if (min >= 60) return `${min / 60} giờ trước`;
  return `${min} phút trước`;
}

export function EventModal({
  open,
  mode,
  event,
  initialStart,
  initialEnd,
  initialGroupId,
  occurrenceStart,
  initialAiResult,
  initialAiPrompt,
  externalUpdateVersion,
  onClose,
  onSaved,
  onReloadEvent,
  onOpenTask,
}: EventModalProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const groupMembers = useAppStore((s) => s.groupMembers);
  const groupOnlineIds = useAppStore((s) => s.groupOnlineIds);
  const appConfig = useAppStore((s) => s.appConfig);
  const eventAlarmRosters = useAppStore((s) => s.eventAlarmRosters);
  const updateAlarmRoster = useAppStore((s) => s.updateAlarmRoster);
  const pushToast = useAppStore((s) => s.pushToast);

  const [actionItems, setActionItems] = useState<TaskItem[]>([]);
  const [newActionTitle, setNewActionTitle] = useState('');
  const [newActionAssignee, setNewActionAssignee] = useState('');
  const [addingAction, setAddingAction] = useState(false);

  const actionEventId = mode !== 'create' && event ? Number(event.seriesMasterId || event.id) : null;

  useEffect(() => {
    if (!open || mode === 'create' || !actionEventId) {
      setActionItems([]);
      return;
    }
    let active = true;
    wsClient
      .request<{ tasks: TaskItem[] }>('TASK_LIST', { eventId: actionEventId })
      .then((resp) => {
        if (active) setActionItems(resp.data.tasks || []);
      })
      .catch(() => {
        // ignore silently
      });
    return () => {
      active = false;
    };
  }, [open, mode, actionEventId]);

  const handleAddActionItem = async () => {
    const clean = newActionTitle.trim();
    if (!clean || !actionEventId || !event) return;
    setAddingAction(true);
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_CREATE', {
        groupId: event.groupId ?? null,
        eventId: actionEventId,
        assigneeId: event.groupId != null && newActionAssignee ? Number(newActionAssignee) : null,
        title: clean,
        priority: 'MEDIUM',
        dueAt: event.endTime || event.startTime,
      });
      setActionItems((prev) => [...prev, resp.data.task]);
      setNewActionTitle('');
      pushToast('Đã thêm việc cần làm cho sự kiện!', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể thêm việc cần làm', 'error');
    } finally {
      setAddingAction(false);
    }
  };

  const handleToggleActionItem = async (item: TaskItem) => {
    const nextStatus = item.status === 'DONE' ? 'TODO' : 'DONE';
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_UPDATE_STATUS', {
        taskId: item.id,
        expectedVersion: item.version,
        status: nextStatus,
      });
      setActionItems((prev) => prev.map((t) => (t.id === item.id ? resp.data.task : t)));
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật việc cần làm', 'error');
    }
  };

  const [alarmFiring, setAlarmFiring] = useState<AlarmFiringSummary | null>(null);
  const [alarmRosterLocal, setAlarmRosterLocal] = useState<AlarmRecipientItem[]>([]);
  const [pingingUserId, setPingingUserId] = useState<number | null>(null);
  const [pingCooldowns, setPingCooldowns] = useState<Record<string, number>>({});
  const [pingNowTick, setPingNowTick] = useState<number>(() => Date.now());

  const [title, setTitle] = useState('');
  const [groupId, setGroupId] = useState<string>('');
  const [location, setLocation] = useState('');
  const [description, setDescription] = useState('');
  const [startLocal, setStartLocal] = useState('');
  const [endLocal, setEndLocal] = useState('');
  const [color, setColor] = useState('#2563EB');
  const [version, setVersion] = useState<number>(1);
  const [reminders, setReminders] = useState<EventReminderSlot[]>([
    { remindBeforeMinutes: 15, channel: 'WEBSOCKET' },
  ]);
  const [recurrenceCfg, setRecurrenceCfg] = useState<RecurrenceConfig>(() =>
    defaultRecurrenceConfig(),
  );
  const [conflictResult, setConflictResult] = useState<ConflictCheckResponse | null>(null);
  const [conflictLoading, setConflictLoading] = useState(false);
  const [freeTimeOpen, setFreeTimeOpen] = useState(false);
  const [scopePrompt, setScopePrompt] = useState<{ kind: 'update' | 'cancel' | 'delete' } | null>(
    null,
  );
  const conflictSeqRef = useRef(0);

  const [error, setError] = useState('');
  const [conflictMsg, setConflictMsg] = useState('');
  const [saving, setSaving] = useState(false);
  const [currentRsvp, setCurrentRsvp] = useState<RsvpStatus | null>(null);

  const [aiPrompt, setAiPrompt] = useState('');
  const [aiLoading, setAiLoading] = useState(false);
  const [aiError, setAiError] = useState('');
  const [aiWarnings, setAiWarnings] = useState<string[]>([]);
  const [aiConflicts, setAiConflicts] = useState<AiConflictItem[]>([]);
  const [aiConflictsStale, setAiConflictsStale] = useState(false);
  const [hasAiApplied, setHasAiApplied] = useState(false);
  const aiAbortRef = useRef<AbortController | null>(null);

  const applyEventToForm = (ev: CalendarEvent) => {
    setTitle(ev.title || '');
    setGroupId(ev.groupId != null ? String(ev.groupId) : '');
    setLocation(ev.location || '');
    setDescription(ev.description || '');
    setStartLocal(toLocalInputValue(ev.startTime));
    setEndLocal(toLocalInputValue(ev.endTime));
    setColor(ev.color || '#2563EB');
    setVersion(Number(ev.version || 1));
    setCurrentRsvp(ev.currentUserRsvp ?? null);
    setRecurrenceCfg(parseRruleToConfig(ev.recurrenceRule, toLocalInputValue(ev.startTime)));
    setReminders(
      Array.isArray(ev.reminders)
        ? ev.reminders.map((r) => ({
            remindBeforeMinutes: r.remindBeforeMinutes,
            channel: r.channel || 'WEBSOCKET',
          }))
        : [{ remindBeforeMinutes: 15, channel: 'WEBSOCKET' }],
    );
  };

  const applyAiResult = (result: AiParseEventResponse) => {
    const mapped = mapAiDraftToFormFields(
      result.draft,
      mode,
      event?.groupId != null ? Number(event.groupId) : null,
    );
    setTitle(mapped.title);
    if (mode === 'create') {
      setGroupId(mapped.groupId);
    }
    setLocation(mapped.location);
    setDescription(mapped.description);
    if (mapped.startLocal) setStartLocal(mapped.startLocal);
    if (mapped.endLocal) setEndLocal(mapped.endLocal);
    setColor(mapped.color);
    setReminders(mapped.reminders);
    setAiWarnings(Array.isArray(result.warnings) ? result.warnings : []);
    setAiConflicts(Array.isArray(result.conflicts) ? result.conflicts : []);
    setAiConflictsStale(false);
    setHasAiApplied(true);
  };

  useEffect(() => {
    if (!open) {
      aiAbortRef.current?.abort();
      aiAbortRef.current = null;
      return;
    }
    setError('');
    setConflictMsg('');
    setAiError('');
    setAiLoading(false);
    setConflictResult(null);
    setConflictLoading(false);
    setScopePrompt(null);
    setFreeTimeOpen(false);
    if (mode === 'create') {
      if (initialAiResult) {
        applyAiResult(initialAiResult);
        setAiPrompt('');
        setCurrentRsvp(null);
        setVersion(1);
        setRecurrenceCfg(
          defaultRecurrenceConfig(
            initialAiResult.draft?.startTime
              ? toLocalInputValue(initialAiResult.draft.startTime)
              : undefined,
          ),
        );
      } else {
        const start = initialStart || new Date(Date.now() + 60 * 60_000);
        const end = initialEnd || new Date(start.getTime() + 60 * 60_000);
        const startLocalVal = toLocalInputValue(start);
        setTitle('');
        setGroupId(initialGroupId != null ? String(initialGroupId) : '');
        setLocation('');
        setDescription('');
        setStartLocal(startLocalVal);
        setEndLocal(toLocalInputValue(end));
        setColor('#2563EB');
        setVersion(1);
        setCurrentRsvp(null);
        setReminders([{ remindBeforeMinutes: 15, channel: 'WEBSOCKET' }]);
        setRecurrenceCfg(defaultRecurrenceConfig(startLocalVal));
        setAiPrompt('');
        setAiWarnings([]);
        setAiConflicts([]);
        setAiConflictsStale(false);
        setHasAiApplied(false);
      }
    } else if (event) {
      applyEventToForm(event);
      if (occurrenceStart) {
        const durMs = Math.max(
          0,
          new Date(event.endTime).getTime() - new Date(event.startTime).getTime(),
        );
        const occStartDate = new Date(occurrenceStart);
        if (!Number.isNaN(occStartDate.getTime())) {
          setStartLocal(toLocalInputValue(occStartDate));
          setEndLocal(toLocalInputValue(new Date(occStartDate.getTime() + durMs)));
        }
      }
      setAiPrompt('');
      setAiWarnings([]);
      setAiConflicts([]);
      setAiConflictsStale(false);
      setHasAiApplied(false);
    }
  }, [open, mode, event?.id, occurrenceStart, initialStart?.getTime(), initialEnd?.getTime(), initialGroupId, initialAiResult, initialAiPrompt]);

  // Debounced live conflict detection
  useEffect(() => {
    if (!open) return;
    const isCreateMode = mode === 'create';
    const isEditable =
      isCreateMode || (event ? canEditEvent(event, user, groups) && event.status !== 'CANCELLED' : false);
    if (!isEditable) {
      setConflictResult(null);
      return;
    }
    const startIso = fromLocalInputToIsoOffset(startLocal);
    const endIso = fromLocalInputToIsoOffset(endLocal);
    if (!startIso || !endIso || new Date(endIso).getTime() <= new Date(startIso).getTime()) {
      setConflictResult(null);
      return;
    }

    const seq = ++conflictSeqRef.current;
    const timer = window.setTimeout(async () => {
      setConflictLoading(true);
      try {
        const payload: Record<string, unknown> = {
          groupId: groupId ? Number(groupId) : null,
          startTime: startIso,
          endTime: endIso,
        };
        if (!isCreateMode && event) {
          payload.excludeEventId = event.id;
          if (event.recurring && (occurrenceStart || event.recurrenceInstanceStart)) {
            payload.excludeOccurrenceStart = occurrenceStart || event.recurrenceInstanceStart;
          }
        }
        const resp = await wsClient.request<ConflictCheckResponse>('EVENT_CHECK_CONFLICTS', payload);
        if (conflictSeqRef.current === seq) {
          setConflictResult(resp.data);
        }
      } catch {
        if (conflictSeqRef.current === seq) {
          setConflictResult(null);
        }
      } finally {
        if (conflictSeqRef.current === seq) {
          setConflictLoading(false);
        }
      }
    }, 350);

    return () => window.clearTimeout(timer);
  }, [open, mode, event?.id, event?.status, event?.recurring, occurrenceStart, startLocal, endLocal, groupId, user, groups]);

  useEffect(() => {
    return () => {
      aiAbortRef.current?.abort();
    };
  }, []);

  // Load latest alarm readiness roster for group event detail
  useEffect(() => {
    if (!open || mode !== 'detail' || !event || event.groupId == null) {
      setAlarmFiring(null);
      setAlarmRosterLocal([]);
      return;
    }
    let active = true;
    const occParam = occurrenceStart || event.recurrenceInstanceStart || event.startTime;
    wsClient
      .request<AlarmEventStatusResponse>('ALARM_EVENT_STATUS', {
        eventId: event.id,
        occurrenceStart: occParam,
      })
      .then((resp) => {
        if (!active) return;
        const firing = resp.data?.firing || null;
        const roster = resp.data?.teamRoster || [];
        setAlarmFiring(firing);
        setAlarmRosterLocal(roster);
        if (firing) {
          updateAlarmRoster(firing.id, roster);
        }
      })
      .catch(() => {
        if (active) {
          setAlarmFiring(null);
          setAlarmRosterLocal([]);
        }
      });
    return () => {
      active = false;
    };
  }, [open, mode, event?.id, event?.groupId, occurrenceStart, updateAlarmRoster]);

  useEffect(() => {
    const hasLocal = Object.values(pingCooldowns).some((sec) => sec > 0);
    const hasServer = effectiveAlarmRoster.some(
      (r) => remainingPingSeconds(r.lastPingedAt, Date.now()) > 0,
    );
    if (!hasLocal && !hasServer) return;
    const timer = window.setInterval(() => {
      setPingNowTick(Date.now());
      setPingCooldowns((prev) => {
        const next: Record<string, number> = {};
        let changed = false;
        for (const [k, v] of Object.entries(prev)) {
          if (v > 1) {
            next[k] = v - 1;
            changed = true;
          } else {
            changed = true;
          }
        }
        return changed ? next : prev;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [pingCooldowns, alarmFiring?.id]);

  const effectiveAlarmRoster: AlarmRecipientItem[] =
    alarmFiring != null && eventAlarmRosters.has(alarmFiring.id)
      ? eventAlarmRosters.get(alarmFiring.id) || alarmRosterLocal
      : alarmRosterLocal;

  const activeAlarmRoster = effectiveAlarmRoster.filter((r) => r.state !== 'SUPERSEDED');

  const canPingAlarm =
    alarmFiring != null &&
    alarmFiring.status === 'ACTIVE' &&
    new Date(alarmFiring.occurrenceEnd).getTime() > Date.now() &&
    event != null &&
    event.status === 'SCHEDULED' &&
    event.groupId != null &&
    user != null &&
    (Number(event.createdBy) === Number(user.id) ||
      groups.get(Number(event.groupId))?.currentUserRole === 'OWNER' ||
      groups.get(Number(event.groupId))?.currentUserRole === 'ADMIN');

  const handlePingFromEventModal = async (targetUserId: number, fullName: string) => {
    if (!alarmFiring) return;
    setPingingUserId(targetUserId);
    try {
      const resp = await wsClient.request<{ teamRoster?: AlarmRecipientItem[] }>('ALARM_PING', {
        firingId: alarmFiring.id,
        targetUserId,
      });
      if (Array.isArray(resp.data?.teamRoster)) {
        setAlarmRosterLocal(resp.data.teamRoster);
        updateAlarmRoster(alarmFiring.id, resp.data.teamRoster);
      }
      setPingCooldowns((prev) => ({ ...prev, [`${alarmFiring.id}:${targetUserId}`]: 60 }));
      setPingNowTick(Date.now());
      pushToast(`Đã gửi nhắc khẩn tới ${fullName}.`, 'success');
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'RATE_LIMITED') {
        const retry = Number(err.details?.retryAfterSeconds || 60);
        setPingCooldowns((prev) => ({ ...prev, [`${alarmFiring.id}:${targetUserId}`]: retry }));
      }
      pushToast(err instanceof Error ? err.message : 'Không thể gửi nhắc lại', 'warning');
    } finally {
      setPingingUserId(null);
    }
  };

  useEffect(() => {
    if (open && mode === 'detail' && externalUpdateVersion && externalUpdateVersion > version) {
      setConflictMsg(`Sự kiện vừa được cập nhật lên phiên bản v${externalUpdateVersion}.`);
    }
  }, [open, mode, externalUpdateVersion, version]);

  if (!open) return null;

  const isCreate = mode === 'create';
  const editable = isCreate || (event ? canEditEvent(event, user, groups) && event.status !== 'CANCELLED' : false);
  const canDelete = !isCreate && event ? canHardDeleteEvent(event, user, groups) : false;
  const canCancel = !isCreate && event ? editable && event.status === 'SCHEDULED' : false;

  const creatableGroups = Array.from(groups.values()).filter((g) => canCreateInGroup(g));

  const handleRunAi = async () => {
    const trimmed = aiPrompt.trim();
    if (!trimmed || aiLoading || !editable) return;

    aiAbortRef.current?.abort();
    const controller = new AbortController();
    aiAbortRef.current = controller;

    setAiError('');
    setAiLoading(true);
    try {
      const hasExistingFormContent =
        hasAiApplied ||
        title.trim() !== '' ||
        location.trim() !== '' ||
        description.trim() !== '' ||
        groupId !== '';

      const currentDraft =
        !isCreate || hasExistingFormContent
          ? buildCurrentDraftPayload({
              title,
              groupId,
              location,
              description,
              startLocal,
              endLocal,
              color,
              reminders,
            })
          : null;

      const result = await apiClient.parseEventWithAi(
        {
          prompt: trimmed,
          mode: isCreate ? 'CREATE' : 'EDIT',
          timezone: getBrowserTimeZone(),
          eventId: !isCreate && event ? event.id : null,
          currentDraft,
        },
        controller.signal,
      );
      if (aiAbortRef.current !== controller) return;
      applyAiResult(result);
      setAiPrompt('');
      pushToast('Đã áp dụng gợi ý AI lên form. Hãy kiểm tra trước khi lưu.', 'success');
    } catch (err) {
      if (controller.signal.aborted) return;
      if (err instanceof ApiRequestError) {
        setAiError(err.message);
      } else {
        setAiError('Không thể phân tích lệnh AI lúc này. Bạn có thể chỉnh trực tiếp trên form.');
      }
    } finally {
      if (aiAbortRef.current === controller) {
        aiAbortRef.current = null;
        setAiLoading(false);
      }
    }
  };

  const effectiveOccurrenceStart = occurrenceStart || event?.recurrenceInstanceStart || event?.startTime || null;
  const isRecurringEvent = !isCreate && Boolean(event?.recurring);
  const isExceptionRow = !isCreate && event?.parentEventId != null;

  const executeSave = async (editScope?: RecurrenceEditScope) => {
    const startIso = fromLocalInputToIsoOffset(startLocal);
    const endIso = fromLocalInputToIsoOffset(endLocal);
    if (!startIso || !endIso) {
      setError('Thời gian bắt đầu hoặc kết thúc không hợp lệ.');
      return;
    }
    if (new Date(endIso).getTime() < new Date(startIso).getTime()) {
      setError('Thời gian kết thúc phải lớn hơn hoặc bằng thời gian bắt đầu.');
      return;
    }

    const rruleStr = buildRruleFromConfig(recurrenceCfg);

    setSaving(true);
    try {
      if (isCreate) {
        await wsClient.request('EVENT_CREATE', {
          groupId: groupId ? Number(groupId) : null,
          title: title.trim(),
          location: location.trim() || null,
          description: description.trim() || null,
          color,
          startTime: startIso,
          endTime: endIso,
          reminders,
          recurrenceRule: rruleStr,
          recurrenceTimezone: getBrowserTimeZone(),
        });
        pushToast('Đã tạo lịch hẹn mới!', 'success');
      } else if (event) {
        const updatePayload: Record<string, unknown> = {
          id: event.id,
          expectedVersion: version,
          title: title.trim(),
          location: location.trim() || null,
          description: description.trim() || null,
          color,
          startTime: startIso,
          endTime: endIso,
          reminders,
        };
        if (editScope) {
          updatePayload.editScope = editScope;
        }
        if (isRecurringEvent && effectiveOccurrenceStart) {
          updatePayload.occurrenceStart = effectiveOccurrenceStart;
        }
        if (!isExceptionRow && editScope !== 'THIS') {
          updatePayload.recurrenceRule = rruleStr ?? '';
          updatePayload.recurrenceTimezone = getBrowserTimeZone();
        }
        await wsClient.request('EVENT_UPDATE', updatePayload);
        pushToast('Đã cập nhật lịch hẹn!', 'success');
      }
      await onSaved();
      onClose();
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'VERSION_CONFLICT') {
        setConflictMsg(err.message || 'Sự kiện vừa được thành viên khác chỉnh sửa.');
      } else {
        setError(err instanceof Error ? err.message : 'Không thể lưu lịch hẹn');
      }
    } finally {
      setSaving(false);
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!editable) return;
    setError('');
    if (isRecurringEvent) {
      setScopePrompt({ kind: 'update' });
      return;
    }
    await executeSave();
  };

  const handleReloadLatest = async () => {
    if (!event) return;
    const latest = await onReloadEvent(event.id);
    if (latest) {
      applyEventToForm(latest);
      setConflictMsg('');
      pushToast('Đã nạp dữ liệu mới nhất lên form.', 'info');
    }
  };

  const executeCancelEvent = async (editScope?: RecurrenceEditScope) => {
    if (!event) return;
    setSaving(true);
    try {
      const payload: Record<string, unknown> = {
        eventId: event.id,
        expectedVersion: version,
      };
      if (editScope) {
        payload.editScope = editScope;
      }
      if (isRecurringEvent && effectiveOccurrenceStart) {
        payload.occurrenceStart = effectiveOccurrenceStart;
      }
      await wsClient.request('EVENT_CANCEL', payload);
      pushToast('Đã hủy lịch hẹn.', 'warning');
      await onSaved();
      onClose();
    } catch (err) {
      if (err instanceof WsApiError && err.code === 'VERSION_CONFLICT') {
        setConflictMsg(err.message);
      } else {
        setError(err instanceof Error ? err.message : 'Không thể hủy lịch');
      }
    } finally {
      setSaving(false);
    }
  };

  const handleCancelEvent = async () => {
    if (!event) return;
    if (isRecurringEvent) {
      setScopePrompt({ kind: 'cancel' });
      return;
    }
    if (!window.confirm('Bạn muốn hủy lịch hẹn này?')) return;
    await executeCancelEvent();
  };

  const executeDeleteEvent = async (editScope?: RecurrenceEditScope) => {
    if (!event) return;
    setSaving(true);
    try {
      const payload: Record<string, unknown> = { eventId: event.id };
      if (editScope) {
        payload.editScope = editScope;
      }
      if (isRecurringEvent && effectiveOccurrenceStart) {
        payload.occurrenceStart = effectiveOccurrenceStart;
      }
      await wsClient.request('EVENT_DELETE', payload);
      pushToast('Đã xóa lịch hẹn.', 'info');
      await onSaved();
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể xóa lịch');
    } finally {
      setSaving(false);
    }
  };

  const handleDeleteEvent = async () => {
    if (!event) return;
    if (isRecurringEvent) {
      setScopePrompt({ kind: 'delete' });
      return;
    }
    if (!window.confirm('Xóa vĩnh viễn sự kiện này? Thao tác không thể hoàn tác.')) return;
    await executeDeleteEvent();
  };

  const handleRsvp = async (rsvpStatus: RsvpStatus) => {
    if (!event) return;
    try {
      await wsClient.request('EVENT_RSVP', { eventId: event.id, rsvpStatus });
      setCurrentRsvp(rsvpStatus);
      await onReloadEvent(event.id);
      await onSaved();
      pushToast(`Đã phản hồi: ${RSVP_LABELS[rsvpStatus]}`, 'success');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể gửi phản hồi RSVP');
    }
  };

  const participants = event?.participants || [];
  const rsvpCounts = participants.reduce(
    (acc, p) => {
      acc[p.rsvpStatus] = (acc[p.rsvpStatus] || 0) + 1;
      return acc;
    },
    {} as Record<string, number>,
  );

  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
      <div className="fixed inset-0 bg-black/45 backdrop-blur-[1px]" onClick={onClose} />
      <div
        role="dialog"
        aria-modal="true"
        className="relative z-10 flex max-h-[92vh] w-full max-w-2xl flex-col overflow-hidden rounded-t-2xl border border-border bg-surface shadow-2xl sm:rounded-2xl"
      >
        <div className="flex items-start justify-between border-b border-border px-5 py-4">
          <div>
            <h2 className="text-base font-semibold">
              {isCreate ? 'Tạo lịch hẹn mới' : editable ? 'Chi tiết & Chỉnh sửa lịch' : 'Chi tiết lịch hẹn'}
            </h2>
            {!isCreate && event && (
              <div className="mt-0.5 text-xs text-muted">
                {event.groupName ? `Nhóm: ${event.groupName}` : 'Lịch cá nhân'} • Tạo bởi{' '}
                {event.creatorFullName || event.creatorUsername} • v{version}
                {event.status === 'CANCELLED' && (
                  <span className="ml-2 rounded bg-danger/15 px-1.5 py-0.5 font-semibold text-danger">
                    ĐÃ HỦY
                  </span>
                )}
              </div>
            )}
          </div>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="flex-1 overflow-y-auto px-5 py-4">
          {appConfig.aiEnabled && editable && (
            <div className="mb-4 rounded-xl border border-primary/25 bg-primary/5 p-3">
              <div className="mb-1.5 flex items-center gap-1.5 text-xs font-semibold text-primary">
                <Sparkles className="h-3.5 w-3.5" />
                <span>
                  {isCreate
                    ? hasAiApplied
                      ? 'Tinh chỉnh bằng AI'
                      : 'Điền nhanh bằng AI'
                    : 'Sửa nhanh bằng AI'}
                </span>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="text"
                  maxLength={500}
                  disabled={aiLoading}
                  value={aiPrompt}
                  onChange={(e) => setAiPrompt(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      void handleRunAi();
                    }
                  }}
                  placeholder={
                    isCreate
                      ? 'VD: Họp nhóm thứ 5 19h ở B204, nhắc trước 30 phút'
                      : 'VD: Dời sang thứ 6 lúc 20h, đổi phòng C102'
                  }
                  className="min-w-0 flex-1 rounded-lg border border-border bg-surface px-3 py-1.5 text-xs outline-none focus:border-primary focus:ring-2 focus:ring-primary/20 disabled:opacity-70"
                />
                <button
                  type="button"
                  disabled={aiLoading || !aiPrompt.trim()}
                  onClick={() => void handleRunAi()}
                  className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
                >
                  {aiLoading ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Sparkles className="h-3.5 w-3.5" />
                  )}
                  Áp dụng
                </button>
              </div>
              {aiError && <p className="mt-1.5 text-[11px] font-medium text-danger">{aiError}</p>}
            </div>
          )}

          {aiWarnings.length > 0 && (
            <div className="mb-3 flex items-start justify-between gap-2 rounded-xl border border-amber-500/35 bg-amber-500/10 p-3 text-xs text-amber-900 dark:text-amber-200">
              <div className="space-y-1">
                <div className="font-semibold">Ghi chú từ AI</div>
                <ul className="list-disc space-y-0.5 pl-4">
                  {aiWarnings.map((w, i) => (
                    <li key={i}>{w}</li>
                  ))}
                </ul>
              </div>
              <button
                type="button"
                onClick={() => setAiWarnings([])}
                className="rounded p-0.5 text-amber-800 hover:bg-amber-500/20 dark:text-amber-200"
                aria-label="Ẩn ghi chú AI"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
          )}

          {aiConflicts.length > 0 && (
            <div
              className={`mb-4 rounded-xl border border-rose-500/35 bg-rose-500/10 p-3 text-xs text-rose-900 transition dark:text-rose-200 ${
                aiConflictsStale ? 'opacity-65' : ''
              }`}
            >
              <div className="mb-1 flex items-center justify-between gap-2">
                <div className="flex items-center gap-1.5 font-semibold">
                  <CalendarX2 className="h-3.5 w-3.5 shrink-0" />
                  <span>
                    Trùng {aiConflicts.length} sự kiện trong lịch của bạn
                    {aiConflictsStale ? ' (theo mốc giờ AI gợi ý)' : ''}
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => setAiConflicts([])}
                  className="rounded p-0.5 hover:bg-rose-500/20"
                  aria-label="Ẩn cảnh báo trùng lịch"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
              <ul className="space-y-0.5 pl-5 text-[11px]">
                {aiConflicts.map((c) => (
                  <li key={c.eventId} className="list-disc">
                    <span className="font-medium">{c.title}</span> ({formatTimeVN(c.startTime)}–
                    {formatTimeVN(c.endTime)} • {formatDateTimeVN(c.startTime).split(' ')[0]} •{' '}
                    {c.groupName || 'Cá nhân'})
                  </li>
                ))}
              </ul>
              <p className="mt-1.5 text-[11px] opacity-85">Bạn vẫn có thể lưu nếu muốn.</p>
            </div>
          )}

          {conflictMsg && (
            <div className="mb-4 flex flex-col justify-between gap-2 rounded-xl border border-warning/50 bg-amber-500/10 p-3 text-xs text-amber-800 dark:text-amber-200 sm:flex-row sm:items-center">
              <div className="flex items-start gap-2">
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                <span>
                  <strong>Xung đột phiên bản:</strong> {conflictMsg}
                </span>
              </div>
              <button
                type="button"
                onClick={handleReloadLatest}
                className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-warning px-2.5 py-1.5 font-semibold text-slate-950 transition hover:brightness-105"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Nạp bản mới nhất
              </button>
            </div>
          )}

          {error && (
            <div className="mb-4 rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2.5 text-sm text-danger">
              {error}
            </div>
          )}

          <div className="grid gap-4 sm:grid-cols-2">
            <div className="sm:col-span-2">
              <label htmlFor="ev-title" className="mb-1 block text-xs font-semibold text-muted">
                Tiêu đề *
              </label>
              <input
                id="ev-title"
                type="text"
                required
                disabled={!editable}
                maxLength={150}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="vd: Họp báo cáo tiến độ tuần"
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary focus:ring-2 focus:ring-primary/20 disabled:opacity-70"
              />
            </div>

            <div>
              <label htmlFor="ev-scope" className="mb-1 block text-xs font-semibold text-muted">
                Phạm vi lịch
              </label>
              <select
                id="ev-scope"
                disabled={!isCreate}
                value={groupId}
                onChange={(e) => setGroupId(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              >
                <option value="">Lịch cá nhân</option>
                {isCreate
                  ? creatableGroups.map((g) => (
                      <option key={g.id} value={String(g.id)}>
                        Nhóm: {g.name}
                      </option>
                    ))
                  : event?.groupId != null && (
                      <option value={String(event.groupId)}>
                        Nhóm: {event.groupName || `#${event.groupId}`}
                      </option>
                    )}
              </select>
            </div>

            <div>
              <label htmlFor="ev-location" className="mb-1 block text-xs font-semibold text-muted">
                <span className="inline-flex items-center gap-1">
                  <MapPin className="h-3 w-3" /> Địa điểm / Link họp
                </span>
              </label>
              <input
                id="ev-location"
                type="text"
                disabled={!editable}
                maxLength={150}
                value={location}
                onChange={(e) => setLocation(e.target.value)}
                placeholder="Phòng B204 hoặc Google Meet"
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            <div>
              <label htmlFor="ev-start" className="mb-1 block text-xs font-semibold text-muted">
                Bắt đầu *
              </label>
              <input
                id="ev-start"
                type="datetime-local"
                required
                disabled={!editable}
                value={startLocal}
                onChange={(e) => {
                  setStartLocal(e.target.value);
                  if (aiConflicts.length > 0) setAiConflictsStale(true);
                }}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            <div>
              <label htmlFor="ev-end" className="mb-1 block text-xs font-semibold text-muted">
                Kết thúc *
              </label>
              <input
                id="ev-end"
                type="datetime-local"
                required
                disabled={!editable}
                value={endLocal}
                onChange={(e) => {
                  setEndLocal(e.target.value);
                  if (aiConflicts.length > 0) setAiConflictsStale(true);
                }}
                className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            {/* Live Conflict Detection Banner */}
            {editable && (
              <div className="sm:col-span-2">
                {conflictLoading ? (
                  <div className="flex items-center gap-1.5 rounded-xl border border-border bg-bg px-3 py-2 text-[11px] text-muted">
                    <Loader2 className="h-3.5 w-3.5 animate-spin text-primary" />
                    <span>Đang kiểm tra trùng lịch{groupId ? ' cả nhóm' : ''}...</span>
                  </div>
                ) : conflictResult?.hasConflicts ? (
                  <div
                    className={`rounded-xl border p-3 text-xs ${
                      conflictResult.hardConflictCount > 0
                        ? 'border-rose-500/35 bg-rose-500/10 text-rose-900 dark:text-rose-200'
                        : 'border-amber-500/35 bg-amber-500/10 text-amber-900 dark:text-amber-200'
                    }`}
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex items-center gap-1.5 font-semibold">
                        <CalendarX2 className="h-3.5 w-3.5 shrink-0" />
                        <span>
                          {conflictResult.hardConflictCount > 0
                            ? `Cảnh báo trùng lịch (${conflictResult.memberConflicts.length} người)`
                            : `Có thể bị trùng lịch (${conflictResult.tentativeConflictCount} phản hồi Có thể)`}
                        </span>
                      </div>
                      {groupId && (
                        <button
                          type="button"
                          onClick={() => setFreeTimeOpen(true)}
                          className="inline-flex items-center gap-1 rounded-lg bg-surface px-2.5 py-1 text-[11px] font-semibold text-primary shadow-xs transition hover:bg-primary hover:text-white"
                        >
                          <Users className="h-3 w-3" />
                          Tìm giờ trống nhóm
                        </button>
                      )}
                    </div>
                    <ul className="mt-2 space-y-1 text-[11px]">
                      {conflictResult.memberConflicts.map((mc) => (
                        <li key={mc.userId} className="flex flex-wrap items-baseline gap-x-1.5">
                          <span className="font-semibold">{mc.fullName}:</span>
                          {mc.conflicts.map((b, bi) => (
                            <span
                              key={bi}
                              className="inline-flex items-center gap-1 rounded bg-surface/60 px-1.5 py-0.5"
                            >
                              {b.privateEvent && <Lock className="h-2.5 w-2.5 opacity-75" />}
                              <span>{b.title}</span>
                              <span className="opacity-75">
                                ({formatTimeVN(b.startTime)}–{formatTimeVN(b.endTime)})
                              </span>
                              {b.busyLevel === 'TENTATIVE' && (
                                <span className="font-semibold text-amber-700 dark:text-amber-300">
                                  [Có thể]
                                </span>
                              )}
                            </span>
                          ))}
                        </li>
                      ))}
                    </ul>
                  </div>
                ) : groupId && conflictResult ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-500/30 bg-emerald-500/8 px-3 py-2 text-[11px] text-emerald-800 dark:text-emerald-200">
                    <span className="inline-flex items-center gap-1.5 font-medium">
                      <CalendarCheck className="h-3.5 w-3.5" />
                      Tất cả thành viên nhóm đều rảnh trong khung giờ này.
                    </span>
                    <button
                      type="button"
                      onClick={() => setFreeTimeOpen(true)}
                      className="inline-flex items-center gap-1 font-semibold text-primary hover:underline"
                    >
                      <Users className="h-3 w-3" />
                      Xem lịch nhóm
                    </button>
                  </div>
                ) : null}
              </div>
            )}

            {/* Recurrence Editor */}
            <div className="sm:col-span-2 rounded-xl border border-border bg-bg/60 p-3">
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-muted">
                  <Repeat className="h-3.5 w-3.5 text-primary" />
                  Lặp lại
                </span>
                {recurrenceCfg.freq !== 'NONE' && (
                  <span className="rounded-full bg-primary/10 px-2.5 py-0.5 text-[11px] font-medium text-primary">
                    {formatRecurrenceSummaryVN(buildRruleFromConfig(recurrenceCfg))}
                  </span>
                )}
              </div>

              {isExceptionRow ? (
                <p className="text-[11px] text-muted">
                  Đây là một buổi được chỉnh sửa riêng lẻ của chuỗi lịch lặp. Khi lưu, bạn có thể chọn áp dụng cho cả chuỗi nếu muốn thay đổi quy tắc lặp.
                </p>
              ) : (
                <div className="space-y-2.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <select
                      disabled={!editable}
                      value={recurrenceCfg.freq}
                      onChange={(e) => {
                        const freq = e.target.value as RecurrenceConfig['freq'];
                        setRecurrenceCfg((prev) => ({
                          ...prev,
                          freq,
                          byDays:
                            freq === 'WEEKLY' && prev.byDays.length === 0
                              ? defaultRecurrenceConfig(startLocal).byDays
                              : prev.byDays,
                        }));
                      }}
                      className="rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs outline-none focus:border-primary disabled:opacity-70"
                    >
                      <option value="NONE">Không lặp lại</option>
                      <option value="DAILY">Hàng ngày</option>
                      <option value="WEEKLY">Hàng tuần</option>
                      <option value="MONTHLY">Hàng tháng</option>
                      <option value="YEARLY">Hàng năm</option>
                    </select>

                    {recurrenceCfg.freq !== 'NONE' && (
                      <>
                        <div className="flex items-center gap-1.5 text-xs text-muted">
                          <span>Mỗi</span>
                          <input
                            type="number"
                            min={1}
                            max={365}
                            disabled={!editable}
                            value={recurrenceCfg.interval}
                            onChange={(e) =>
                              setRecurrenceCfg((prev) => ({
                                ...prev,
                                interval: Math.max(1, Math.min(365, Number(e.target.value) || 1)),
                              }))
                            }
                            className="w-16 rounded-lg border border-border bg-surface px-2 py-1 text-center text-xs text-fg outline-none focus:border-primary"
                          />
                          <span>
                            {recurrenceCfg.freq === 'DAILY'
                              ? 'ngày'
                              : recurrenceCfg.freq === 'WEEKLY'
                                ? 'tuần'
                                : recurrenceCfg.freq === 'MONTHLY'
                                  ? 'tháng'
                                  : 'năm'}
                          </span>
                        </div>

                        <select
                          disabled={!editable}
                          value={recurrenceCfg.endMode}
                          onChange={(e) =>
                            setRecurrenceCfg((prev) => ({
                              ...prev,
                              endMode: e.target.value as RecurrenceConfig['endMode'],
                            }))
                          }
                          className="rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs outline-none focus:border-primary"
                        >
                          <option value="NEVER">Không kết thúc</option>
                          <option value="COUNT">Sau số lần</option>
                          <option value="UNTIL">Đến ngày</option>
                        </select>

                        {recurrenceCfg.endMode === 'COUNT' && (
                          <div className="flex items-center gap-1 text-xs text-muted">
                            <input
                              type="number"
                              min={1}
                              max={500}
                              disabled={!editable}
                              value={recurrenceCfg.count}
                              onChange={(e) =>
                                setRecurrenceCfg((prev) => ({
                                  ...prev,
                                  count: Math.max(1, Math.min(500, Number(e.target.value) || 1)),
                                }))
                              }
                              className="w-16 rounded-lg border border-border bg-surface px-2 py-1 text-center text-xs text-fg outline-none focus:border-primary"
                            />
                            <span>lần</span>
                          </div>
                        )}

                        {recurrenceCfg.endMode === 'UNTIL' && (
                          <input
                            type="date"
                            disabled={!editable}
                            value={recurrenceCfg.untilDate}
                            onChange={(e) =>
                              setRecurrenceCfg((prev) => ({
                                ...prev,
                                untilDate: e.target.value,
                              }))
                            }
                            className="rounded-lg border border-border bg-surface px-2.5 py-1 text-xs text-fg outline-none focus:border-primary"
                          />
                        )}
                      </>
                    )}
                  </div>

                  {recurrenceCfg.freq === 'WEEKLY' && (
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="mr-1 text-[11px] text-muted">Lặp vào:</span>
                      {DAY_TOKENS.map((tok) => {
                        const active = recurrenceCfg.byDays.includes(tok);
                        return (
                          <button
                            key={tok}
                            type="button"
                            disabled={!editable}
                            onClick={() =>
                              setRecurrenceCfg((prev) => {
                                const exists = prev.byDays.includes(tok);
                                const next = exists
                                  ? prev.byDays.filter((d) => d !== tok)
                                  : [...prev.byDays, tok];
                                return {
                                  ...prev,
                                  byDays: next.length > 0 ? next : [tok],
                                };
                              })
                            }
                            className={`h-7 min-w-8 rounded-lg border px-2 text-[11px] font-semibold transition ${
                              active
                                ? 'border-primary bg-primary text-white'
                                : 'border-border bg-surface text-muted hover:text-fg'
                            }`}
                          >
                            {DAY_TOKEN_LABELS[tok]}
                          </button>
                        );
                      })}
                    </div>
                  )}
                </div>
              )}
            </div>

            <div className="sm:col-span-2">
              <span className="mb-1.5 block text-xs font-semibold text-muted">Màu hiển thị</span>
              <div className="flex flex-wrap gap-2">
                {EVENT_COLORS.map((hex) => (
                  <button
                    key={hex}
                    type="button"
                    disabled={!editable}
                    onClick={() => setColor(hex)}
                    style={{ backgroundColor: hex }}
                    className={`h-7 w-7 rounded-full transition ${
                      color.toUpperCase() === hex.toUpperCase()
                        ? 'scale-110 ring-2 ring-offset-2 ring-offset-surface ring-fg'
                        : 'opacity-80 hover:opacity-100'
                    }`}
                    aria-label={`Chọn màu ${hex}`}
                  />
                ))}
              </div>
            </div>

            <div className="sm:col-span-2">
              <label htmlFor="ev-desc" className="mb-1 block text-xs font-semibold text-muted">
                Mô tả / Ghi chú
              </label>
              <textarea
                id="ev-desc"
                rows={2}
                disabled={!editable}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                placeholder="Nội dung chi tiết của cuộc họp..."
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
              />
            </div>

            {/* Reminders */}
            <div className="sm:col-span-2">
              <div className="mb-1.5 flex items-center justify-between">
                <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-muted">
                  <Bell className="h-3.5 w-3.5" /> Mốc nhắc nhở
                </span>
                {editable && (
                  <button
                    type="button"
                    onClick={() =>
                      setReminders((prev) => [...prev, { remindBeforeMinutes: 30, channel: 'WEBSOCKET' }])
                    }
                    className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-xs font-medium text-primary hover:bg-primary/10"
                  >
                    <Plus className="h-3.5 w-3.5" /> Thêm mốc nhắc
                  </button>
                )}
              </div>

              {!appConfig.mailEnabled && (
                <p className="mb-2 text-[11px] text-muted">
                  Lưu ý: Kênh nhắc qua Email chưa được bật trên máy chủ (đang dùng thông báo realtime trên web).
                </p>
              )}

              {reminders.length === 0 ? (
                <p className="text-xs text-muted">Không đặt nhắc nhở.</p>
              ) : (
                <div className="space-y-2">
                  {reminders.map((r, idx) => (
                    <div key={idx} className="flex items-center gap-2">
                      <select
                        disabled={!editable}
                        value={r.remindBeforeMinutes}
                        onChange={(e) => {
                          const next = [...reminders];
                          next[idx] = { ...next[idx], remindBeforeMinutes: Number(e.target.value) };
                          setReminders(next);
                        }}
                        className="flex-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary disabled:opacity-70"
                      >
                        {REMINDER_PRESETS.map((m) => (
                          <option key={m} value={m}>
                            {formatPreset(m)}
                          </option>
                        ))}
                        {!REMINDER_PRESETS.includes(r.remindBeforeMinutes) && (
                          <option value={r.remindBeforeMinutes}>{r.remindBeforeMinutes} phút trước</option>
                        )}
                      </select>

                      <select
                        disabled={!editable}
                        value={r.channel}
                        onChange={(e) => {
                          const next = [...reminders];
                          next[idx] = { ...next[idx], channel: e.target.value as ReminderChannel };
                          setReminders(next);
                        }}
                        className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary disabled:opacity-70"
                      >
                        <option value="WEBSOCKET">Thông báo Web</option>
                        {appConfig.mailEnabled && <option value="EMAIL">Email</option>}
                        {appConfig.mailEnabled && <option value="BOTH">Web + Email</option>}
                      </select>

                      {editable && (
                        <button
                          type="button"
                          onClick={() => setReminders((prev) => prev.filter((_, i) => i !== idx))}
                          className="flex h-7 w-7 items-center justify-center rounded-lg text-muted hover:bg-danger/10 hover:text-danger"
                          aria-label="Xóa mốc nhắc"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>

          {/* RSVP Section */}
          {!isCreate && event && event.groupId != null && (
            <div className="mt-5 border-t border-border pt-4">
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">
                  Xác nhận tham gia (RSVP)
                </h3>
                <div className="flex gap-2 text-[11px] text-muted">
                  <span className="text-emerald-600 dark:text-emerald-400">
                    ✓ {rsvpCounts.ACCEPTED || 0}
                  </span>
                  <span className="text-amber-600 dark:text-amber-400">
                    ? {rsvpCounts.TENTATIVE || 0}
                  </span>
                  <span className="text-danger">✕ {rsvpCounts.DECLINED || 0}</span>
                </div>
              </div>

              {event.status === 'SCHEDULED' && (
                <div className="mb-3 flex flex-wrap gap-2">
                  {(
                    [
                      { status: 'ACCEPTED', label: 'Tham gia', icon: Check },
                      { status: 'TENTATIVE', label: 'Có thể', icon: HelpCircle },
                      { status: 'DECLINED', label: 'Từ chối', icon: X },
                    ] as const
                  ).map(({ status, label, icon: Icon }) => {
                    const active = currentRsvp === status;
                    return (
                      <button
                        key={status}
                        type="button"
                        onClick={() => handleRsvp(status)}
                        className={`inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-xs font-medium transition ${
                          active
                            ? 'border-primary bg-primary text-white'
                            : 'border-border bg-bg text-fg hover:bg-surface-2'
                        }`}
                      >
                        <Icon className="h-3.5 w-3.5" />
                        {label}
                      </button>
                    );
                  })}
                </div>
              )}

              {participants.length > 0 && (
                <div className="max-h-32 space-y-1 overflow-y-auto rounded-xl border border-border bg-bg p-2">
                  {participants.map((p) => (
                    <div
                      key={p.userId}
                      className="flex items-center justify-between px-2 py-1 text-xs"
                    >
                      <span className="font-medium text-fg">
                        {p.fullName} <span className="text-muted">@{p.username}</span>
                      </span>
                      <span className="text-muted">
                        {RSVP_LABELS[p.rsvpStatus] || p.rsvpStatus}
                        {p.respondedAt ? ` • ${formatDateTimeVN(p.respondedAt)}` : ''}
                      </span>
                    </div>
                  ))}
                </div>
              )}

              {/* Live Alarm Readiness Card */}
              {alarmFiring && effectiveAlarmRoster.length > 0 && (
                <div className="mt-4 rounded-xl border border-primary/25 bg-primary/5 p-3">
                  <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-xs">
                    <span className="inline-flex items-center gap-1.5 font-semibold text-fg">
                      <BellRing className="h-3.5 w-3.5 text-primary" />
                      Điểm danh báo thức gần nhất
                    </span>
                    <span className="text-[11px] text-muted">
                      {activeAlarmRoster.filter((r) => r.state === 'ACKED').length}/
                      {activeAlarmRoster.length} đã sẵn sàng • nhắc trước{' '}
                      {alarmFiring.remindBeforeMinutes}p
                    </span>
                  </div>
                  <div className="max-h-36 space-y-1 overflow-y-auto">
                    {effectiveAlarmRoster.map((r) => {
                      const isSelf = user != null && Number(r.userId) === Number(user.id);
                      const cdKey = `${alarmFiring.id}:${r.userId}`;
                      const cd = Math.max(
                        pingCooldowns[cdKey] || 0,
                        remainingPingSeconds(r.lastPingedAt, pingNowTick),
                      );
                      const liveOnlineSet =
                        event.groupId != null ? groupOnlineIds.get(Number(event.groupId)) : undefined;
                      const isOnline = liveOnlineSet
                        ? liveOnlineSet.has(Number(r.userId))
                        : r.online;
                      const showPing =
                        canPingAlarm &&
                        !isSelf &&
                        (r.state === 'PENDING' || r.state === 'SNOOZED');
                      return (
                        <div
                          key={r.userId}
                          className="flex items-center justify-between gap-2 rounded-lg bg-surface px-2.5 py-1.5 text-xs"
                        >
                          <div className="flex min-w-0 items-center gap-2">
                            <span
                              className={`h-2 w-2 shrink-0 rounded-full ${
                                isOnline ? 'bg-success' : 'bg-muted/40'
                              }`}
                            />
                            <span className="truncate font-medium text-fg">{r.fullName}</span>
                          </div>
                          <div className="flex shrink-0 items-center gap-2">
                            {r.state === 'ACKED' && (
                              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:text-emerald-300">
                                <CheckCircle2 className="h-3 w-3" /> Sẵn sàng
                              </span>
                            )}
                            {r.state === 'SNOOZED' && (
                              <span className="rounded-full bg-amber-500/15 px-2 py-0.5 text-[10px] font-semibold text-amber-800 dark:text-amber-300">
                                Snooze{r.snoozeUntil ? ` ${formatTimeVN(r.snoozeUntil)}` : ''}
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
                            {showPing && (
                              <button
                                type="button"
                                disabled={cd > 0 || pingingUserId === r.userId}
                                onClick={() => handlePingFromEventModal(r.userId, r.fullName)}
                                className="inline-flex items-center gap-1 rounded-lg border border-primary/35 bg-primary/10 px-2 py-0.5 text-[10px] font-semibold text-primary transition hover:bg-primary hover:text-white disabled:opacity-55"
                              >
                                {pingingUserId === r.userId ? (
                                  <Loader2 className="h-2.5 w-2.5 animate-spin" />
                                ) : (
                                  <Send className="h-2.5 w-2.5" />
                                )}
                                {cd > 0 ? `${cd}s` : 'Nhắc lại'}
                              </button>
                            )}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </div>
              )}
            </div>
          )}

          {/* Footer actions inside form so submit works naturally */}
          {/* Linked Time-block Task & Action Items Section */}
          {!isCreate && event && (
            <div className="mt-5 space-y-3 border-t border-border pt-4">
              {event.linkedTaskId != null && (
                <div className="flex items-center justify-between gap-2 rounded-xl border border-primary/25 bg-primary/8 px-3 py-2 text-xs">
                  <span className="inline-flex items-center gap-1.5 font-semibold text-primary">
                    <CheckSquare className="h-3.5 w-3.5" />
                    Time-block của: {event.linkedTaskTitle || 'Công việc'}
                    {event.linkedTaskStatus === 'DONE' && (
                      <span className="rounded bg-emerald-500/20 px-1.5 py-0.5 text-[10px] text-emerald-700 dark:text-emerald-300">
                        Đã xong
                      </span>
                    )}
                  </span>
                  {onOpenTask && (
                    <button
                      type="button"
                      onClick={() => {
                        onClose();
                        onOpenTask(Number(event.linkedTaskId));
                      }}
                      className="font-semibold text-primary hover:underline"
                    >
                      Mở công việc
                    </button>
                  )}
                </div>
              )}

              <div>
                <div className="mb-2 flex items-center justify-between">
                  <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-muted">
                    <CheckSquare className="h-3.5 w-3.5 text-primary" />
                    Việc cần làm / Action Items ({actionItems.length})
                  </h3>
                  {event.recurring && (
                    <span className="text-[11px] italic text-muted">Áp dụng cho cả chuỗi lặp</span>
                  )}
                </div>

                {actionItems.length > 0 && (
                  <div className="mb-2 space-y-1.5">
                    {actionItems.map((it) => (
                      <div
                        key={it.id}
                        className="flex items-center gap-2 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs"
                      >
                        <button
                          type="button"
                          onClick={() => void handleToggleActionItem(it)}
                          className={`flex h-4 w-4 shrink-0 items-center justify-center rounded border ${
                            it.status === 'DONE'
                              ? 'border-emerald-500 bg-emerald-500 text-white'
                              : 'border-border bg-surface text-transparent'
                          }`}
                        >
                          <Check className="h-3 w-3" />
                        </button>
                        <button
                          type="button"
                          onClick={() => onOpenTask?.(it.id)}
                          className={`flex-1 truncate text-left font-medium hover:text-primary ${
                            it.status === 'DONE' ? 'line-through text-muted' : 'text-fg'
                          }`}
                        >
                          {it.title}
                        </button>
                        {it.assigneeFullName && (
                          <span className="shrink-0 text-[10px] text-muted">{it.assigneeFullName}</span>
                        )}
                      </div>
                    ))}
                  </div>
                )}

                {editable && (
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      type="text"
                      value={newActionTitle}
                      onChange={(e) => setNewActionTitle(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          void handleAddActionItem();
                        }
                      }}
                      placeholder="Thêm việc cần làm sau cuộc họp..."
                      className="min-w-[180px] flex-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs outline-none focus:border-primary"
                    />
                    {event.groupId != null && (
                      <select
                        value={newActionAssignee}
                        onChange={(e) => setNewActionAssignee(e.target.value)}
                        className="rounded-lg border border-border bg-bg px-2 py-1.5 text-xs outline-none"
                      >
                        <option value="">Chưa giao</option>
                        {(groupMembers.get(Number(event.groupId)) || []).map((m) => (
                          <option key={m.userId} value={m.userId}>
                            {m.fullName}
                          </option>
                        ))}
                      </select>
                    )}
                    <button
                      type="button"
                      disabled={addingAction || !newActionTitle.trim()}
                      onClick={() => void handleAddActionItem()}
                      className="inline-flex items-center gap-1 rounded-lg bg-primary/10 px-2.5 py-1.5 text-xs font-semibold text-primary hover:bg-primary/20 disabled:opacity-50"
                    >
                      <Plus className="h-3.5 w-3.5" /> Thêm
                    </button>
                  </div>
                )}
              </div>
            </div>
          )}

          {/* Action Buttons */}
          <div className="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-border pt-4">
            <div className="flex items-center gap-2">
              {canCancel && (
                <button
                  type="button"
                  disabled={saving}
                  onClick={handleCancelEvent}
                  className="rounded-lg border border-warning/50 bg-amber-500/10 px-3 py-2 text-xs font-semibold text-amber-800 transition hover:bg-amber-500/20 dark:text-amber-300"
                >
                  Hủy lịch
                </button>
              )}
              {canDelete && (
                <button
                  type="button"
                  disabled={saving}
                  onClick={handleDeleteEvent}
                  className="rounded-lg border border-danger/40 bg-danger/10 px-3 py-2 text-xs font-semibold text-danger transition hover:bg-danger/20"
                >
                  Xóa vĩnh viễn
                </button>
              )}
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                className="rounded-lg border border-border px-4 py-2 text-xs font-medium text-fg transition hover:bg-surface-2"
              >
                Đóng
              </button>
              {editable && (
                <button
                  type="submit"
                  disabled={saving}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
                >
                  {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                  {isCreate ? 'Tạo lịch' : 'Lưu thay đổi'}
                </button>
              )}
            </div>
          </div>
        </form>
      </div>

      <RecurrenceScopeModal
        open={scopePrompt != null}
        actionLabel={
          scopePrompt?.kind === 'cancel'
            ? 'Hủy lịch'
            : scopePrompt?.kind === 'delete'
              ? 'Xóa lịch'
              : 'Cập nhật'
        }
        eventTitle={event?.title || title}
        occurrenceStart={effectiveOccurrenceStart}
        onCancel={() => setScopePrompt(null)}
        onConfirm={(scope) => {
          const kind = scopePrompt?.kind;
          setScopePrompt(null);
          if (kind === 'cancel') void executeCancelEvent(scope);
          else if (kind === 'delete') void executeDeleteEvent(scope);
          else void executeSave(scope);
        }}
      />

      <FindFreeTimeModal
        open={freeTimeOpen}
        initialGroupId={groupId ? Number(groupId) : null}
        initialDate={startLocal ? new Date(startLocal) : new Date()}
        initialDurationMinutes={
          startLocal && endLocal
            ? Math.max(
                15,
                Math.round(
                  (new Date(endLocal).getTime() - new Date(startLocal).getTime()) / 60_000,
                ),
              )
            : 60
        }
        excludeEventId={!isCreate && event ? event.id : null}
        onClose={() => setFreeTimeOpen(false)}
        onApplySlot={(gid, start, end) => {
          if (isCreate) {
            setGroupId(String(gid));
          }
          setStartLocal(toLocalInputValue(start));
          setEndLocal(toLocalInputValue(end));
        }}
      />
    </div>
  );
}
