import { type FormEvent, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  CalendarX2,
  Loader2,
  Lock,
  RefreshCw,
  Trash2,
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
  TaskItem,
} from '../../types/api';
import {
  buildRruleFromConfig,
  defaultRecurrenceConfig,
  parseRruleToConfig,
} from '../../lib/recurrence';
import { useAppStore } from '../../store/useAppStore';
import { wsClient, WsApiError } from '../../lib/wsClient';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import {
  buildCurrentDraftPayload,
  getBrowserTimeZone,
  mapAiDraftToFormFields,
} from '../../lib/aiDraftMapper';
import {
  canCreateInGroup,
  canEditEvent,
  canHardDeleteEvent,
} from '../../lib/permissions';
import {
  fromLocalInputToIsoOffset,
  toLocalInputValue,
} from '../../lib/dateUtils';
import { RecurrenceScopeModal } from './RecurrenceScopeModal';
import { FindFreeTimeModal } from './FindFreeTimeModal';
import { EventDetailsTab } from './drawer/EventDetailsTab';
import { EventScheduleTab } from './drawer/EventScheduleTab';
import { EventActionsTab } from './drawer/EventActionsTab';

interface EventDrawerProps {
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

type DrawerTab = 'details' | 'schedule' | 'actions';

export function EventDrawer({
  open,
  mode,
  event,
  initialStart,
  initialEnd,
  initialGroupId,
  occurrenceStart,
  initialAiResult,
  externalUpdateVersion,
  onClose,
  onSaved,
  onReloadEvent,
  onOpenTask,
}: EventDrawerProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const groupMembers = useAppStore((s) => s.groupMembers);
  const appConfig = useAppStore((s) => s.appConfig);
  const eventAlarmRosters = useAppStore((s) => s.eventAlarmRosters);
  const updateAlarmRoster = useAppStore((s) => s.updateAlarmRoster);
  const pushToast = useAppStore((s) => s.pushToast);

  const [tab, setTab] = useState<DrawerTab>('details');
  const [title, setTitle] = useState('');
  const [groupId, setGroupId] = useState('');
  const [location, setLocation] = useState('');
  const [meetingUrl, setMeetingUrl] = useState('');
  const [description, setDescription] = useState('');
  const [startLocal, setStartLocal] = useState('');
  const [endLocal, setEndLocal] = useState('');
  const [color, setColor] = useState('#2563EB');
  const [version, setVersion] = useState(1);
  const [reminders, setReminders] = useState<EventReminderSlot[]>([
    { remindBeforeMinutes: 15, channel: 'WEBSOCKET' },
  ]);
  const [recurrenceCfg, setRecurrenceCfg] = useState<RecurrenceConfig>(() =>
    defaultRecurrenceConfig(),
  );

  const [conflictResult, setConflictResult] = useState<ConflictCheckResponse | null>(null);
  const [conflictLoading, setConflictLoading] = useState(false);
  const conflictSeqRef = useRef(0);
  const [freeTimeOpen, setFreeTimeOpen] = useState(false);
  const [scopePrompt, setScopePrompt] = useState<'update' | 'cancel' | 'delete' | null>(null);

  const [aiPrompt, setAiPrompt] = useState('');
  const [aiLoading, setAiLoading] = useState(false);
  const [aiError, setAiError] = useState('');
  const [aiWarnings, setAiWarnings] = useState<string[]>([]);
  const [aiConflicts, setAiConflicts] = useState<AiConflictItem[]>([]);
  const [aiConflictsStale, setAiConflictsStale] = useState(false);
  const [hasAiApplied, setHasAiApplied] = useState(false);
  const aiAbortRef = useRef<AbortController | null>(null);

  const [actionItems, setActionItems] = useState<TaskItem[]>([]);
  const [alarmFiring, setAlarmFiring] = useState<AlarmFiringSummary | null>(null);
  const [alarmRosterLocal, setAlarmRosterLocal] = useState<AlarmRecipientItem[]>([]);
  const [pingingUserId, setPingingUserId] = useState<number | null>(null);
  const [pingCooldowns, setPingCooldowns] = useState<Record<string, number>>({});

  const [error, setError] = useState('');
  const [conflictMsg, setConflictMsg] = useState('');
  const [saving, setSaving] = useState(false);

  const actionEventId = mode !== 'create' && event ? Number(event.seriesMasterId || event.id) : null;

  const applyEventToForm = (ev: CalendarEvent) => {
    setTitle(ev.title || '');
    setGroupId(ev.groupId != null ? String(ev.groupId) : '');
    setLocation(ev.location || '');
    setMeetingUrl(ev.meetingUrl || '');
    setDescription(ev.description || '');
    setStartLocal(toLocalInputValue(ev.startTime));
    setEndLocal(toLocalInputValue(ev.endTime));
    setColor(ev.color || '#2563EB');
    setVersion(Number(ev.version || 1));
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
    if (mode === 'create') setGroupId(mapped.groupId);
    setLocation(mapped.location);
    setMeetingUrl(mapped.meetingUrl || '');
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
    setTab('details');
    setError('');
    setConflictMsg('');
    setAiError('');
    setAiLoading(false);
    setScopePrompt(null);
    setFreeTimeOpen(false);
    if (mode === 'create') {
      if (initialAiResult) {
        applyAiResult(initialAiResult);
        setAiPrompt('');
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
        setMeetingUrl('');
        setDescription('');
        setStartLocal(startLocalVal);
        setEndLocal(toLocalInputValue(end));
        setColor('#2563EB');
        setVersion(1);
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
        const durMs = Math.max(0, new Date(event.endTime).getTime() - new Date(event.startTime).getTime());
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
  }, [open, mode, event?.id, occurrenceStart, initialStart?.getTime(), initialEnd?.getTime(), initialGroupId, initialAiResult]);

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
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [open, mode, actionEventId]);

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
        if (firing) updateAlarmRoster(firing.id, roster);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [open, mode, event?.id, event?.groupId, occurrenceStart, updateAlarmRoster]);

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
        if (conflictSeqRef.current === seq) setConflictResult(resp.data);
      } catch {
        if (conflictSeqRef.current === seq) setConflictResult(null);
      } finally {
        if (conflictSeqRef.current === seq) setConflictLoading(false);
      }
    }, 350);
    return () => window.clearTimeout(timer);
  }, [open, mode, event?.id, event?.status, event?.recurring, occurrenceStart, startLocal, endLocal, groupId, user, groups]);

  useEffect(() => {
    if (open && mode === 'detail' && externalUpdateVersion && externalUpdateVersion > version) {
      setConflictMsg(`Sự kiện vừa được cập nhật lên phiên bản v${externalUpdateVersion}.`);
    }
  }, [open, mode, externalUpdateVersion, version]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !scopePrompt && !freeTimeOpen) onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, scopePrompt, freeTimeOpen, onClose]);

  useEffect(() => {
    const hasLocal = Object.values(pingCooldowns).some((sec) => sec > 0);
    if (!hasLocal) return;
    const timer = window.setInterval(() => {
      setPingCooldowns((prev) => {
        const next: Record<string, number> = {};
        for (const [k, v] of Object.entries(prev)) {
          if (v > 1) next[k] = v - 1;
        }
        return next;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [pingCooldowns]);

  if (!open) return null;

  const isCreate = mode === 'create';
  const editable = isCreate || (event ? canEditEvent(event, user, groups) && event.status !== 'CANCELLED' : false);
  const canDelete = !isCreate && event ? canHardDeleteEvent(event, user, groups) : false;
  const canCancel = !isCreate && event ? editable && event.status === 'SCHEDULED' : false;
  const isRecurringEvent = !isCreate && Boolean(event?.recurring);
  const isExceptionRow = !isCreate && event?.parentEventId != null;
  const effectiveOccurrenceStart = occurrenceStart || event?.recurrenceInstanceStart || event?.startTime || null;
  const creatableGroups = Array.from(groups.values()).filter((g) => canCreateInGroup(g));

  const effectiveAlarmRoster: AlarmRecipientItem[] =
    alarmFiring != null && eventAlarmRosters.has(alarmFiring.id)
      ? eventAlarmRosters.get(alarmFiring.id) || alarmRosterLocal
      : alarmRosterLocal;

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

  const handleRunAi = async () => {
    const trimmed = aiPrompt.trim();
    if (!trimmed || aiLoading || !editable) return;
    aiAbortRef.current?.abort();
    const controller = new AbortController();
    aiAbortRef.current = controller;
    setAiError('');
    setAiLoading(true);
    try {
      const hasExisting =
        hasAiApplied ||
        title.trim() !== '' ||
        location.trim() !== '' ||
        meetingUrl.trim() !== '' ||
        description.trim() !== '' ||
        groupId !== '';
      const currentDraft =
        !isCreate || hasExisting
          ? buildCurrentDraftPayload({
              title,
              groupId,
              location,
              meetingUrl,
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
      pushToast('Đã áp dụng gợi ý AI lên form.', 'success');
    } catch (err) {
      if (controller.signal.aborted) return;
      setAiError(
        err instanceof ApiRequestError ? err.message : 'Không thể phân tích lệnh AI lúc này.',
      );
    } finally {
      if (aiAbortRef.current === controller) {
        aiAbortRef.current = null;
        setAiLoading(false);
      }
    }
  };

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
    setError('');
    try {
      if (isCreate) {
        await wsClient.request('EVENT_CREATE', {
          groupId: groupId ? Number(groupId) : null,
          title: title.trim(),
          location: location.trim() || null,
          meetingUrl: meetingUrl.trim() || null,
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
        const payload: Record<string, unknown> = {
          id: event.id,
          expectedVersion: version,
          title: title.trim(),
          location: location.trim() || null,
          // Tri-state: send "" explicitly to clear existing meetingUrl
          meetingUrl: meetingUrl.trim(),
          description: description.trim() || null,
          color,
          startTime: startIso,
          endTime: endIso,
          reminders,
        };
        if (editScope) payload.editScope = editScope;
        if (isRecurringEvent && effectiveOccurrenceStart) {
          payload.occurrenceStart = effectiveOccurrenceStart;
        }
        if (!isExceptionRow && editScope !== 'THIS') {
          payload.recurrenceRule = rruleStr ?? '';
          payload.recurrenceTimezone = getBrowserTimeZone();
        }
        await wsClient.request('EVENT_UPDATE', payload);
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
    if (isRecurringEvent) {
      setScopePrompt('update');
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

  const executeCancel = async (editScope?: RecurrenceEditScope) => {
    if (!event) return;
    setSaving(true);
    try {
      const payload: Record<string, unknown> = { eventId: event.id, expectedVersion: version };
      if (editScope) payload.editScope = editScope;
      if (isRecurringEvent && effectiveOccurrenceStart) payload.occurrenceStart = effectiveOccurrenceStart;
      await wsClient.request('EVENT_CANCEL', payload);
      pushToast('Đã hủy lịch hẹn.', 'warning');
      await onSaved();
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể hủy lịch');
    } finally {
      setSaving(false);
    }
  };

  const executeDelete = async (editScope?: RecurrenceEditScope) => {
    if (!event) return;
    setSaving(true);
    try {
      const payload: Record<string, unknown> = { eventId: event.id };
      if (editScope) payload.editScope = editScope;
      if (isRecurringEvent && effectiveOccurrenceStart) payload.occurrenceStart = effectiveOccurrenceStart;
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

  const handlePingUser = async (targetUserId: number, fullName: string) => {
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
      pushToast(`Đã gửi nhắc khẩn tới ${fullName}.`, 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể gửi nhắc lại', 'warning');
    } finally {
      setPingingUserId(null);
    }
  };

  const tabs: Array<{ id: DrawerTab; label: string }> = [
    { id: 'details', label: 'Chi tiết' },
    { id: 'schedule', label: 'Lặp & Nhắc nhở' },
    ...(isCreate ? [] : [{ id: 'actions' as DrawerTab, label: `Việc cần làm (${actionItems.length})` }]),
  ];

  return (
    <div className="fixed inset-0 z-50 flex justify-end">
      <div className="fixed inset-0 bg-black/30 backdrop-blur-[1px]" onClick={onClose} />

      <form
        onSubmit={handleSubmit}
        role="dialog"
        aria-modal="true"
        className="ta-glass-strong animate-drawer-in relative z-10 flex h-full w-full max-w-xl flex-col border-y-0 border-r-0"
      >
        {/* Header */}
        <div className="flex shrink-0 items-center justify-between border-b border-border px-5 py-4">
          <div className="min-w-0">
            <h2 className="truncate text-base font-bold text-fg">
              {isCreate ? 'Tạo lịch hẹn mới' : editable ? 'Chỉnh sửa lịch hẹn' : 'Chi tiết lịch hẹn'}
            </h2>
            {!editable && !isCreate && (
              <p className="mt-0.5 inline-flex items-center gap-1 text-[11px] text-muted">
                <Lock className="h-3 w-3" /> Chế độ chỉ xem
              </p>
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

        {/* Tabs */}
        <div className="flex shrink-0 gap-1 border-b border-border px-5 pt-2">
          {tabs.map((t) => (
            <button
              key={t.id}
              type="button"
              onClick={() => setTab(t.id)}
              className={`border-b-2 px-3 py-2 text-xs font-semibold transition ${
                tab === t.id
                  ? 'border-primary text-primary'
                  : 'border-transparent text-muted hover:text-fg'
              }`}
            >
              {t.label}
            </button>
          ))}
        </div>

        {/* Body */}
        <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4">
          {conflictMsg && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-500/40 bg-amber-500/10 px-3.5 py-2.5 text-xs text-amber-800 dark:text-amber-200">
              <span className="flex items-center gap-1.5">
                <AlertTriangle className="h-4 w-4 shrink-0" />
                {conflictMsg}
              </span>
              <button
                type="button"
                onClick={() => void handleReloadLatest()}
                className="inline-flex items-center gap-1 rounded-lg bg-amber-500 px-2.5 py-1 font-semibold text-white"
              >
                <RefreshCw className="h-3 w-3" /> Tải bản mới
              </button>
            </div>
          )}

          {error && (
            <div className="rounded-xl border border-danger/35 bg-danger/10 px-3.5 py-2.5 text-xs text-danger">
              {error}
            </div>
          )}

          {tab === 'details' && (
            <EventDetailsTab
              isCreate={isCreate}
              editable={editable}
              aiEnabled={Boolean(appConfig.aiEnabled)}
              creatableGroups={creatableGroups}
              title={title}
              setTitle={setTitle}
              groupId={groupId}
              setGroupId={setGroupId}
              location={location}
              setLocation={setLocation}
              meetingUrl={meetingUrl}
              setMeetingUrl={setMeetingUrl}
              description={description}
              setDescription={setDescription}
              startLocal={startLocal}
              setStartLocal={setStartLocal}
              endLocal={endLocal}
              setEndLocal={setEndLocal}
              color={color}
              setColor={setColor}
              conflictLoading={conflictLoading}
              conflictResult={conflictResult}
              onOpenFindFreeTime={() => setFreeTimeOpen(true)}
              aiPrompt={aiPrompt}
              setAiPrompt={setAiPrompt}
              aiLoading={aiLoading}
              aiError={aiError}
              aiWarnings={aiWarnings}
              aiConflicts={aiConflicts}
              aiConflictsStale={aiConflictsStale}
              onRunAi={() => void handleRunAi()}
              markAiConflictsStale={() => setAiConflictsStale(true)}
            />
          )}

          {tab === 'schedule' && (
            <EventScheduleTab
              editable={editable}
              isExceptionRow={isExceptionRow}
              mailEnabled={Boolean(appConfig.mailEnabled)}
              recurrenceCfg={recurrenceCfg}
              setRecurrenceCfg={setRecurrenceCfg}
              reminders={reminders}
              setReminders={setReminders}
            />
          )}

          {tab === 'actions' && !isCreate && event && actionEventId != null && (
            <EventActionsTab
              event={event}
              actionEventId={actionEventId}
              actionItems={actionItems}
              setActionItems={setActionItems}
              groupMembers={event.groupId != null ? groupMembers.get(Number(event.groupId)) || [] : []}
              alarmFiring={alarmFiring}
              alarmRoster={effectiveAlarmRoster}
              canPingAlarm={canPingAlarm}
              pingingUserId={pingingUserId}
              pingCooldowns={pingCooldowns}
              onPingUser={(uid, name) => void handlePingUser(uid, name)}
              onOpenTask={onOpenTask}
            />
          )}
        </div>

        {/* Sticky footer */}
        <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-t border-border bg-surface px-5 py-3.5">
          <div className="flex items-center gap-1.5">
            {canCancel && (
              <button
                type="button"
                disabled={saving}
                onClick={() => {
                  if (isRecurringEvent) setScopePrompt('cancel');
                  else if (window.confirm('Bạn muốn hủy lịch hẹn này?')) void executeCancel();
                }}
                className="inline-flex items-center gap-1 rounded-xl border border-amber-500/35 px-3 py-2 text-xs font-semibold text-amber-700 hover:bg-amber-500/10 dark:text-amber-300"
              >
                <CalendarX2 className="h-3.5 w-3.5" /> Hủy lịch
              </button>
            )}
            {canDelete && (
              <button
                type="button"
                disabled={saving}
                onClick={() => {
                  if (isRecurringEvent) setScopePrompt('delete');
                  else if (window.confirm('Xóa vĩnh viễn sự kiện này? Thao tác không thể hoàn tác.')) {
                    void executeDelete();
                  }
                }}
                className="inline-flex items-center gap-1 rounded-xl border border-danger/35 px-3 py-2 text-xs font-semibold text-danger hover:bg-danger/10"
              >
                <Trash2 className="h-3.5 w-3.5" /> Xóa
              </button>
            )}
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              className="rounded-xl border border-border px-4 py-2 text-xs font-semibold text-fg hover:bg-surface-2"
            >
              Đóng
            </button>
            {editable && (
              <button
                type="submit"
                disabled={saving}
                className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-5 py-2 text-xs font-semibold text-white shadow-xs transition hover:bg-primary-hover disabled:opacity-60"
              >
                {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                {isCreate ? 'Tạo lịch hẹn' : 'Lưu thay đổi'}
              </button>
            )}
          </div>
        </div>
      </form>

      <RecurrenceScopeModal
        open={scopePrompt != null}
        actionLabel={
          scopePrompt === 'delete'
            ? 'Xóa lịch'
            : scopePrompt === 'cancel'
              ? 'Hủy lịch'
              : 'Lưu thay đổi'
        }
        eventTitle={title || event?.title}
        occurrenceStart={effectiveOccurrenceStart}
        onCancel={() => setScopePrompt(null)}
        onConfirm={async (scope) => {
          const kind = scopePrompt;
          setScopePrompt(null);
          if (kind === 'delete') await executeDelete(scope);
          else if (kind === 'cancel') await executeCancel(scope);
          else await executeSave(scope);
        }}
      />

      <FindFreeTimeModal
        open={freeTimeOpen}
        initialGroupId={groupId ? Number(groupId) : null}
        onClose={() => setFreeTimeOpen(false)}
        onApplySlot={(gid, start, end) => {
          setGroupId(String(gid));
          setStartLocal(toLocalInputValue(start));
          setEndLocal(toLocalInputValue(end));
          setFreeTimeOpen(false);
        }}
      />
    </div>
  );
}
