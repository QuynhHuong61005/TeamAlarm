import { useCallback, useEffect, useRef, useState } from 'react';
import { Navigate, Route, Routes, useNavigate } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { apiClient } from './lib/apiClient';
import { wsClient } from './lib/wsClient';
import { broadcastLogout, subscribeLogout } from './lib/authChannel';
import { playAlarmChime, showBrowserNotification } from './lib/alarmAudio';
import { shouldPlayAlarmSound, shouldShowNotificationToast } from './lib/userPreferences';
import { getVisibleRange } from './lib/calendarLayout';
import { toIsoWithLocalOffset, startOfDay } from './lib/dateUtils';
import { useAppStore } from './store/useAppStore';
import { LandingPage } from './pages/LandingPage';
import { LoginPage } from './pages/LoginPage';
import { RegisterPage } from './pages/RegisterPage';
import { ForgotPasswordPage } from './pages/ForgotPasswordPage';
import { JoinGroupPage } from './pages/JoinGroupPage';
import { TodayPage } from './pages/TodayPage';
import { CalendarPage } from './pages/CalendarPage';
import { TasksPage } from './pages/TasksPage';
import { GroupsPage } from './pages/GroupsPage';
import { PollsPage } from './pages/PollsPage';
import { SettingsPage } from './pages/SettingsPage';
import { AdminPage } from './pages/AdminPage';
import { AppShell } from './components/layout/AppShell';
import { EventPopover } from './components/calendar/EventPopover';
import { EventDrawer } from './components/calendar/EventDrawer';
import { TaskModal } from './components/tasks/TaskModal';
import { AiQuickCreateModal } from './components/calendar/AiQuickCreateModal';
import { FindFreeTimeModal } from './components/calendar/FindFreeTimeModal';
import { ToastContainer } from './components/overlays/ToastContainer';
import { getLocalTodayBounds } from './lib/taskUtils';
import type {
  AiParseEventResponse,
  AlarmRecipientItem,
  CalendarEvent,
  GroupMember,
  GroupSummary,
  NotificationItem,
  ReminderTriggeredPayload,
  TaskAlarmTriggeredPayload,
  TaskItem,
  User,
  UserPreferences,
} from './types/api';

interface TaskModalState {
  open: boolean;
  mode: 'create' | 'detail';
  task: TaskItem | null;
  initialGroupId?: number | null;
  initialEventId?: number | null;
  initialDueAt?: Date | null;
  externalVersion?: number | null;
}

interface EventPopoverState {
  open: boolean;
  event: CalendarEvent | null;
  occurrenceStart?: string | null;
  anchorRect?: DOMRect | null;
}

interface EventDrawerState {
  open: boolean;
  mode: 'create' | 'detail';
  event: CalendarEvent | null;
  initialStart?: Date;
  initialEnd?: Date;
  initialGroupId?: number | null;
  occurrenceStart?: string | null;
  initialAiResult?: AiParseEventResponse | null;
  initialAiPrompt?: string;
  externalVersion?: number | null;
}

export function App() {
  const navigate = useNavigate();

  const authChecked = useAppStore((s) => s.authChecked);
  const user = useAppStore((s) => s.user);
  const setAuthChecked = useAppStore((s) => s.setAuthChecked);
  const setUser = useAppStore((s) => s.setUser);
  const setAppConfig = useAppStore((s) => s.setAppConfig);
  const setWsStatus = useAppStore((s) => s.setWsStatus);
  const clearWorkspace = useAppStore((s) => s.clearWorkspace);
  const pushToast = useAppStore((s) => s.pushToast);

  const [eventPopover, setEventPopover] = useState<EventPopoverState>({
    open: false,
    event: null,
  });
  const [eventModal, setEventModal] = useState<EventDrawerState>({
    open: false,
    mode: 'create',
    event: null,
  });
  const [taskModal, setTaskModal] = useState<TaskModalState>({
    open: false,
    mode: 'create',
    task: null,
  });
  const [aiQuickOpen, setAiQuickOpen] = useState(false);
  const [findFreeTimeOpen, setFindFreeTimeOpen] = useState(false);
  const activeModalEventIdRef = useRef<number | null>(null);
  activeModalEventIdRef.current = eventModal.open && eventModal.mode === 'detail' ? eventModal.event?.id ?? null : null;
  const activeModalTaskIdRef = useRef<number | null>(null);
  activeModalTaskIdRef.current = taskModal.open && taskModal.mode === 'detail' ? taskModal.task?.id ?? null : null;

  const refreshGroups = useCallback(async () => {
    const resp = await wsClient.request<{ groups: GroupSummary[] }>('GROUP_LIST', {});
    const list = resp.data.groups || [];
    useAppStore.getState().setGroups(list);
    await Promise.all(
      list.map(async (g) => {
        try {
          const d = await wsClient.request<{
            members: GroupMember[];
            onlineUserIds: number[];
          }>('GROUP_DETAIL', { groupId: g.id });
          useAppStore.getState().setGroupDetail(g.id, d.data.members || [], d.data.onlineUserIds || []);
        } catch {
          // ignore
        }
      }),
    );
  }, []);

  const refreshInvitations = useCallback(async () => {
    const resp = await wsClient.request<{ invitations: Array<Record<string, unknown>> }>(
      'GROUP_INVITATIONS_MY',
      {},
    );
    useAppStore.getState().setInvitations(resp.data.invitations || []);
  }, []);

  const refreshNotifications = useCallback(async () => {
    const resp = await wsClient.request<{ notifications: NotificationItem[]; unreadCount: number }>(
      'NOTIFICATION_LIST',
      { limit: 40, unreadOnly: false },
    );
    useAppStore
      .getState()
      .setNotifications(resp.data.notifications || [], Number(resp.data.unreadCount || 0));
  }, []);

  const refreshCalendar = useCallback(async () => {
    const st = useAppStore.getState();
    const range = getVisibleRange(st.viewMode, st.anchorDate);
    const resp = await wsClient.request<{ events: CalendarEvent[] }>('CALENDAR_UNIFIED', {
      from: toIsoWithLocalOffset(range.from),
      to: toIsoWithLocalOffset(range.to),
      includeCancelled: true,
    });
    st.replaceEvents(resp.data.events || []);
    if (resp.serverTime) st.setLastSyncAt(resp.serverTime);
  }, []);

  const refreshUpcomingEvents = useCallback(async () => {
    try {
      const from = startOfDay(new Date());
      const to = new Date(from.getTime() + 48 * 60 * 60_000);
      const resp = await wsClient.request<{ events: CalendarEvent[] }>('CALENDAR_UNIFIED', {
        from: toIsoWithLocalOffset(from),
        to: toIsoWithLocalOffset(to),
        includeCancelled: true,
      });
      useAppStore.getState().replaceUpcomingEvents(resp.data.events || []);
    } catch {
      // ignore silently if reconnecting
    }
  }, []);

  const refreshPollBadge = useCallback(async () => {
    try {
      const resp = await wsClient.request<{ unvotedOpenCount: number }>('POLL_LIST', {});
      useAppStore.getState().setUnvotedOpenPollCount(Number(resp.data.unvotedOpenCount || 0));
    } catch {
      // ignore
    }
  }, []);

  const refreshTasks = useCallback(async () => {
    try {
      const { end } = getLocalTodayBounds();
      const resp = await wsClient.request<{ tasks: TaskItem[]; badgeCount?: number }>('TASK_LIST', {
        scope: 'ALL',
        todayEnd: toIsoWithLocalOffset(end),
      });
      useAppStore.getState().replaceTasks(resp.data.tasks || []);
      if (typeof resp.data.badgeCount === 'number') {
        useAppStore.getState().setTaskBadgeCount(resp.data.badgeCount);
      }
    } catch {
      // ignore
    }
  }, []);

  const refreshWorkspace = useCallback(async () => {
    await Promise.all([
      refreshGroups(),
      refreshInvitations(),
      refreshNotifications(),
      refreshCalendar(),
      refreshUpcomingEvents(),
      refreshPollBadge(),
      refreshTasks(),
    ]);
  }, [refreshGroups, refreshInvitations, refreshNotifications, refreshCalendar, refreshUpcomingEvents, refreshPollBadge, refreshTasks]);

  const forceLocalLogout = useCallback(
    (message?: string, notifyOtherTabs = false) => {
      wsClient.disconnect();
      clearWorkspace();
      setEventPopover({ open: false, event: null });
      setEventModal({ open: false, mode: 'create', event: null });
      setTaskModal({ open: false, mode: 'create', task: null });
      setAiQuickOpen(false);
      if (notifyOtherTabs) {
        broadcastLogout(message);
      }
      navigate('/login', { replace: true, state: message ? { message } : undefined });
    },
    [clearWorkspace, navigate],
  );

  const connectAndHydrate = useCallback(async () => {
    await wsClient.connect();
    const resumePayload: Record<string, unknown> = {};
    const lastSync = useAppStore.getState().lastSyncAt;
    if (lastSync) {
      resumePayload.lastSyncAt = lastSync;
    }
    const resp = await wsClient.request<{
      user: User;
      undeliveredNotifications?: NotificationItem[];
      unreadCount?: number;
      deltaEvents?: CalendarEvent[];
      activeAlarms?: ReminderTriggeredPayload[];
      activeTaskAlarms?: TaskAlarmTriggeredPayload[];
      taskBadgeCount?: number;
      unvotedOpenPollCount?: number;
      preferences?: UserPreferences;
    }>('AUTH_RESUME', resumePayload);

    setUser(resp.data.user);
    if (resp.data.preferences) {
      useAppStore.getState().setPreferences(resp.data.preferences);
    }
    const prefs = resp.data.preferences ?? useAppStore.getState().preferences;
    if (resp.serverTime) {
      useAppStore.getState().setLastSyncAt(resp.serverTime);
    }
    if (typeof resp.data.unvotedOpenPollCount === 'number') {
      useAppStore.getState().setUnvotedOpenPollCount(resp.data.unvotedOpenPollCount);
    }
    if (typeof resp.data.taskBadgeCount === 'number') {
      useAppStore.getState().setTaskBadgeCount(resp.data.taskBadgeCount);
    }
    if (Array.isArray(resp.data.deltaEvents) && resp.data.deltaEvents.length > 0) {
      useAppStore.getState().mergeEvents(resp.data.deltaEvents);
    }
    if (Array.isArray(resp.data.activeAlarms) && resp.data.activeAlarms.length > 0) {
      useAppStore.getState().enqueueCatchUpAlarms(resp.data.activeAlarms);
      if (shouldPlayAlarmSound(prefs, false)) {
        playAlarmChime(prefs.alarmSound, prefs.alarmVolume);
        showBrowserNotification(
          resp.data.activeAlarms[0].eventTitle || 'Báo thức TeamAlarm',
          'Bạn có báo thức đang chờ xác nhận!',
        );
      }
    }
    if (Array.isArray(resp.data.activeTaskAlarms) && resp.data.activeTaskAlarms.length > 0) {
      useAppStore.getState().enqueueCatchUpAlarms(resp.data.activeTaskAlarms);
      if (shouldPlayAlarmSound(prefs, false)) {
        playAlarmChime(prefs.alarmSound, prefs.alarmVolume);
        showBrowserNotification(
          resp.data.activeTaskAlarms[0].taskTitle || 'Nhắc hạn công việc',
          'Bạn có công việc đang cần xử lý!',
        );
      }
    }
    if ((resp.data.undeliveredNotifications || []).length > 0) {
      pushToast(
        `Bạn có ${resp.data.undeliveredNotifications!.length} thông báo mới trong lúc ngoại tuyến.`,
        'info',
      );
    }
    await refreshWorkspace();
  }, [pushToast, refreshWorkspace, setUser]);

  // Register WS lifecycle & push handlers once
  useEffect(() => {
    const unsubs = [
      wsClient.onStatusChange((st) => setWsStatus(st)),
      wsClient.onReconnect(async () => {
        if (!useAppStore.getState().user) return;
        try {
          await connectAndHydrate();
          pushToast('Đã kết nối lại và đồng bộ dữ liệu mới nhất!', 'success');
        } catch {
          forceLocalLogout('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.', true);
        }
      }),
      wsClient.onPush('EVENT_CHANGED', (data, serverTime) => {
        const st = useAppStore.getState();
        if (serverTime) st.setLastSyncAt(serverTime);
        const changeType = String(data.changeType || '');
        const ev = data.event as CalendarEvent | undefined;
        if (!ev) return;
        if (ev.recurring || ev.recurrenceRule || ev.parentEventId != null) {
          void Promise.all([refreshCalendar(), refreshUpcomingEvents()]).catch(() => {});
        } else {
          st.applyEventChange(changeType, ev);
        }

        if (activeModalEventIdRef.current === Number(ev.id)) {
          if (changeType === 'DELETED') {
            setEventModal({ open: false, mode: 'create', event: null });
            pushToast('Sự kiện đang xem đã bị xóa.', 'warning');
          } else if (changeType === 'UPDATED' || changeType === 'CANCELLED' || changeType === 'COMPLETED') {
            setEventModal((prev) =>
              prev.open && prev.event?.id === ev.id
                ? { ...prev, externalVersion: Number(ev.version || 0) }
                : prev,
            );
          }
        }
        if (changeType === 'DELETED') {
          setEventPopover((prev) =>
            prev.open && prev.event?.id === Number(ev.id)
              ? { open: false, event: null }
              : prev,
          );
        }
      }),
      wsClient.onPush('GROUP_CHANGED', async () => {
        try {
          await refreshWorkspace();
        } catch {
          // ignore
        }
      }),
      wsClient.onPush('NOTIFICATION_NEW', (data) => {
        const n = data.notification as NotificationItem | undefined;
        if (!n) return;
        useAppStore.getState().prependNotification(n);
        if (shouldShowNotificationToast(useAppStore.getState().preferences, n.type)) {
          pushToast(
            `${n.title}: ${n.message}`,
            n.type === 'REMINDER' || n.type === 'ALARM_PING' ? 'warning' : 'info',
          );
        }
      }),
      wsClient.onPush('REMINDER_TRIGGERED', (data) => {
        const alarm = data as unknown as ReminderTriggeredPayload;
        if (!alarm?.eventId) return;
        const prefs = useAppStore.getState().preferences;
        const isUrgent = alarm.triggerReason === 'PING';
        if (shouldPlayAlarmSound(prefs, isUrgent)) {
          playAlarmChime(prefs.alarmSound, prefs.alarmVolume);
          showBrowserNotification(
            alarm.eventTitle || 'Nhắc nhở TeamAlarm',
            isUrgent
              ? `${alarm.pingedByFullName || 'Người chủ trì'} vừa gọi nhắc bạn!`
              : 'Sự kiện sắp đến giờ!',
          );
        }
        useAppStore.getState().enqueueOrUpdateAlarm(alarm);
      }),
      wsClient.onPush('ALARM_DISMISSED', (data) => {
        if (data?.firingId != null) {
          useAppStore.getState().dismissAlarmByFiringId(Number(data.firingId));
        }
      }),
      wsClient.onPush('ALARM_STATE_CHANGED', (data) => {
        if (data?.firingId != null && Array.isArray(data.teamRoster)) {
          useAppStore
            .getState()
            .updateAlarmRoster(Number(data.firingId), data.teamRoster as AlarmRecipientItem[]);
        }
      }),
      wsClient.onPush('POLL_CHANGED', () => {
        void refreshPollBadge();
      }),
      wsClient.onPush('TASK_CHANGED', (data) => {
        const st = useAppStore.getState();
        const changeType = String(data.changeType || '');
        const task = data.task as TaskItem | undefined;
        const tid = Number(data.taskId ?? task?.id ?? 0);
        if (changeType === 'DELETED' && tid > 0) {
          st.removeTask(tid);
          if (activeModalTaskIdRef.current === tid) {
            setTaskModal({ open: false, mode: 'create', task: null });
            pushToast('Công việc đang xem đã bị xóa.', 'warning');
          }
        } else if (task) {
          st.upsertTask(task);
          if (activeModalTaskIdRef.current === Number(task.id)) {
            setTaskModal((prev) =>
              prev.open && prev.task?.id === task.id
                ? { ...prev, externalVersion: Number(task.version || 0) }
                : prev,
            );
          }
        } else {
          void refreshTasks();
        }
        void refreshTasks();
      }),
      wsClient.onPush('TASK_ALARM_TRIGGERED', (data) => {
        const alarm = data as unknown as TaskAlarmTriggeredPayload;
        if (!alarm?.taskId) return;
        const prefs = useAppStore.getState().preferences;
        const isUrgent = alarm.triggerReason === 'PING' || alarm.triggerKind === 'PING';
        if (shouldPlayAlarmSound(prefs, isUrgent)) {
          playAlarmChime(prefs.alarmSound, prefs.alarmVolume);
          showBrowserNotification(
            alarm.taskTitle || 'Nhắc hạn công việc',
            alarm.triggerKind === 'OVERDUE'
              ? 'Công việc đã quá hạn!'
              : isUrgent
                ? `${alarm.pingedByFullName || 'Thành viên'} vừa thúc tiến độ!`
                : 'Công việc sắp đến hạn!',
          );
        }
        useAppStore.getState().enqueueOrUpdateAlarm({ ...alarm, kind: 'TASK' });
      }),
      wsClient.onPush('TASK_ALARM_DISMISSED', (data) => {
        if (data?.firingId != null) {
          useAppStore.getState().dismissAlarmByFiringId(Number(data.firingId), 'TASK');
        }
      }),
      wsClient.onPush('PRESENCE_CHANGED', (data) => {
        useAppStore
          .getState()
          .updatePresence(
            Number(data.userId),
            Boolean(data.online),
            Array.isArray(data.groupIds) ? data.groupIds.map(Number) : [],
          );
      }),
      wsClient.onPush('USER_PROFILE_UPDATED', (data) => {
        const profile = data.user as { id?: number; fullName?: string; avatarUrl?: string | null } | undefined;
        if (profile?.id != null) {
          useAppStore.getState().applyUserProfileUpdate({
            id: Number(profile.id),
            fullName: profile.fullName,
            avatarUrl: profile.avatarUrl ?? null,
          });
        }
      }),
      wsClient.onPush('USER_PREFERENCES_UPDATED', (data) => {
        const prefs = data.preferences as UserPreferences | undefined;
        if (prefs) {
          useAppStore.getState().setPreferences(prefs);
        }
      }),
      wsClient.onPush('FORCE_LOGOUT', (data) => {
        const msg =
          typeof data.message === 'string'
            ? data.message
            : 'Phiên đăng nhập của bạn đã bị thu hồi.';
        forceLocalLogout(msg, true);
      }),
      subscribeLogout((reason) => {
        wsClient.disconnect();
        clearWorkspace();
        setEventPopover({ open: false, event: null });
        setEventModal({ open: false, mode: 'create', event: null });
        setAiQuickOpen(false);
        navigate('/login', { replace: true, state: reason ? { message: reason } : undefined });
      }),
    ];

    return () => {
      for (const fn of unsubs) fn();
    };
  }, [clearWorkspace, connectAndHydrate, forceLocalLogout, navigate, pushToast, refreshPollBadge, refreshTasks, refreshWorkspace, setWsStatus]);

  // Initial app boot: config + session check
  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const [cfg, me] = await Promise.allSettled([apiClient.getConfig(), apiClient.getMe()]);
        if (!active) return;
        if (cfg.status === 'fulfilled') {
          setAppConfig(cfg.value);
        }
        if (me.status === 'fulfilled' && me.value?.user) {
          setUser(me.value.user);
          await connectAndHydrate();
        }
      } catch {
        // ignore boot errors; user stays logged out
      } finally {
        if (active) setAuthChecked(true);
      }
    })();
    return () => {
      active = false;
    };
  }, [connectAndHydrate, setAppConfig, setAuthChecked, setUser]);

  const handleLogout = useCallback(async () => {
    try {
      await apiClient.logout();
    } catch {
      // ignore
    }
    forceLocalLogout(undefined, true);
  }, [forceLocalLogout]);

  const openCreateEvent = useCallback((start?: Date, end?: Date, groupId?: number | null) => {
    setEventModal({
      open: true,
      mode: 'create',
      event: null,
      initialStart: start,
      initialEnd: end,
      initialGroupId: groupId ?? null,
      occurrenceStart: null,
      initialAiResult: null,
      initialAiPrompt: undefined,
      externalVersion: null,
    });
  }, []);

  const handleAiQuickParsed = useCallback((result: AiParseEventResponse, prompt: string) => {
    setAiQuickOpen(false);
    setEventModal({
      open: true,
      mode: 'create',
      event: null,
      initialAiResult: result,
      initialAiPrompt: prompt,
      externalVersion: null,
    });
  }, []);

  const fetchEventDetail = useCallback(async (eventId: number): Promise<CalendarEvent | null> => {
    try {
      const resp = await wsClient.request<{ event: CalendarEvent }>('EVENT_DETAIL', { eventId });
      const ev = resp.data.event;
      if (ev) useAppStore.getState().setEventOptimistic(ev);
      return ev || null;
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tải chi tiết sự kiện', 'error');
      return null;
    }
  }, [pushToast]);

  const openEventDetail = useCallback(
    async (
      eventId: number,
      occurrenceStart?: string,
      clickedEvent?: CalendarEvent,
      anchorRect?: DOMRect,
    ) => {
      const cached =
        clickedEvent ||
        useAppStore.getState().events.get(String(eventId)) ||
        useAppStore.getState().upcomingEvents.get(String(eventId)) ||
        null;
      const effectiveOccStart =
        occurrenceStart || cached?.recurrenceInstanceStart || cached?.startTime || null;
      if (cached) {
        setEventPopover({
          open: true,
          event: cached,
          occurrenceStart: effectiveOccStart,
          anchorRect: anchorRect ?? null,
        });
      }
      const latest = await fetchEventDetail(eventId);
      if (latest) {
        setEventPopover((prev) =>
          cached && !prev.open
            ? prev
            : {
                open: true,
                event: latest,
                occurrenceStart: effectiveOccStart,
                anchorRect: anchorRect ?? prev.anchorRect ?? null,
              },
        );
      }
    },
    [fetchEventDetail],
  );

  const openEventDrawerForEdit = useCallback(
    (ev: CalendarEvent, occStart?: string | null) => {
      setEventPopover({ open: false, event: null });
      setEventModal({
        open: true,
        mode: 'detail',
        event: ev,
        occurrenceStart: occStart || ev.recurrenceInstanceStart || ev.startTime || null,
        externalVersion: null,
      });
    },
    [],
  );

  const openCreateTask = useCallback((groupId?: number | null, eventId?: number | null, dueAt?: Date | null) => {
    setTaskModal({
      open: true,
      mode: 'create',
      task: null,
      initialGroupId: groupId ?? null,
      initialEventId: eventId ?? null,
      initialDueAt: dueAt ?? null,
      externalVersion: null,
    });
  }, []);

  const fetchTaskDetail = useCallback(async (taskId: number): Promise<TaskItem | null> => {
    try {
      const resp = await wsClient.request<{ task: TaskItem }>('TASK_DETAIL', { taskId });
      const t = resp.data.task;
      if (t) useAppStore.getState().upsertTask(t);
      return t || null;
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tải chi tiết công việc', 'error');
      return null;
    }
  }, [pushToast]);

  const openTaskDetail = useCallback(
    async (taskOrId: TaskItem | number) => {
      const tid = typeof taskOrId === 'number' ? taskOrId : taskOrId.id;
      const cached =
        typeof taskOrId === 'object' ? taskOrId : useAppStore.getState().tasks.get(Number(tid)) || null;
      if (cached) {
        setTaskModal({
          open: true,
          mode: 'detail',
          task: cached,
          externalVersion: null,
        });
      }
      const latest = await fetchTaskDetail(tid);
      if (latest) {
        setTaskModal({
          open: true,
          mode: 'detail',
          task: latest,
          externalVersion: null,
        });
      }
    },
    [fetchTaskDetail],
  );

  if (!authChecked) {
    return (
      <div className="flex h-screen items-center justify-center bg-bg text-muted">
        <Loader2 className="mr-2 h-5 w-5 animate-spin text-primary" />
        <span className="text-sm font-medium">Đang tải TeamAlarm...</span>
      </div>
    );
  }

  const protectedWrap = (node: React.ReactNode) =>
    user ? (
      <AppShell
        onCreateEvent={openCreateEvent}
        onOpenAiQuick={() => setAiQuickOpen(true)}
        onOpenFindFreeTime={() => setFindFreeTimeOpen(true)}
        onOpenEvent={openEventDetail}
        onOpenTask={(tid) => void openTaskDetail(tid)}
        onRefreshWorkspace={refreshWorkspace}
        onLogout={handleLogout}
      >
        {node}
      </AppShell>
    ) : (
      <Navigate to="/login" replace />
    );

  return (
    <>
      <Routes>
        <Route
          path="/"
          element={user ? <Navigate to="/app/today" replace /> : <LandingPage />}
        />
        <Route
          path="/login"
          element={
            user ? (
              <Navigate to="/app/today" replace />
            ) : (
              <LoginPage onAuthenticated={connectAndHydrate} />
            )
          }
        />
        <Route
          path="/register"
          element={
            user ? (
              <Navigate to="/app/today" replace />
            ) : (
              <RegisterPage onAuthenticated={connectAndHydrate} />
            )
          }
        />
        <Route
          path="/forgot-password"
          element={
            user ? <Navigate to="/app/today" replace /> : <ForgotPasswordPage />
          }
        />
        <Route
          path="/join/:code"
          element={<JoinGroupPage onRefreshWorkspace={refreshWorkspace} />}
        />
        <Route
          path="/app"
          element={<Navigate to="/app/today" replace />}
        />
        <Route
          path="/app/today"
          element={protectedWrap(
            <TodayPage
              onCreateEvent={openCreateEvent}
              onOpenAiQuick={() => setAiQuickOpen(true)}
              onOpenEvent={openEventDetail}
              onOpenTask={(t) => void openTaskDetail(t)}
            />,
          )}
        />
        <Route
          path="/app/calendar"
          element={protectedWrap(
            <CalendarPage
              onCreateAt={openCreateEvent}
              onOpenEvent={openEventDetail}
              onOpenTask={(tid) => void openTaskDetail(tid)}
            />,
          )}
        />
        <Route
          path="/app/tasks"
          element={protectedWrap(
            <TasksPage
              onCreateTask={(gid) => openCreateTask(gid)}
              onOpenTask={(t) => void openTaskDetail(t)}
            />,
          )}
        />
        <Route
          path="/app/groups"
          element={protectedWrap(<GroupsPage onRefreshWorkspace={refreshWorkspace} />)}
        />
        <Route
          path="/app/groups/:groupId"
          element={protectedWrap(<GroupsPage onRefreshWorkspace={refreshWorkspace} />)}
        />
        <Route
          path="/app/polls"
          element={protectedWrap(<PollsPage onOpenEvent={openEventDetail} />)}
        />
        <Route path="/app/settings" element={protectedWrap(<SettingsPage />)} />
        <Route path="/app/admin" element={protectedWrap(<AdminPage />)} />
        <Route path="*" element={<Navigate to={user ? '/app/today' : '/'} replace />} />
      </Routes>

      <EventPopover
        open={eventPopover.open}
        event={eventPopover.event}
        occurrenceStart={eventPopover.occurrenceStart}
        anchorRect={eventPopover.anchorRect}
        onClose={() => setEventPopover({ open: false, event: null })}
        onEdit={openEventDrawerForEdit}
        onChanged={async () => {
          await Promise.all([refreshCalendar(), refreshUpcomingEvents()]);
        }}
        onReloadEvent={fetchEventDetail}
      />

      <EventDrawer
        open={eventModal.open}
        mode={eventModal.mode}
        event={eventModal.event}
        initialStart={eventModal.initialStart}
        initialEnd={eventModal.initialEnd}
        initialGroupId={eventModal.initialGroupId}
        occurrenceStart={eventModal.occurrenceStart}
        initialAiResult={eventModal.initialAiResult}
        initialAiPrompt={eventModal.initialAiPrompt}
        externalUpdateVersion={eventModal.externalVersion}
        onClose={() =>
          setEventModal((prev) => ({
            ...prev,
            open: false,
            initialGroupId: null,
            occurrenceStart: null,
            initialAiResult: null,
            initialAiPrompt: undefined,
          }))
        }
        onSaved={async () => {
          await Promise.all([refreshCalendar(), refreshUpcomingEvents()]);
        }}
        onReloadEvent={fetchEventDetail}
        onOpenTask={(tid) => void openTaskDetail(tid)}
      />

      <TaskModal
        open={taskModal.open}
        mode={taskModal.mode}
        task={taskModal.task}
        initialGroupId={taskModal.initialGroupId}
        initialEventId={taskModal.initialEventId}
        initialDueAt={taskModal.initialDueAt}
        externalUpdateVersion={taskModal.externalVersion}
        onClose={() =>
          setTaskModal((prev) => ({
            ...prev,
            open: false,
            initialGroupId: null,
            initialEventId: null,
            initialDueAt: null,
          }))
        }
        onSaved={async () => {
          await Promise.all([refreshTasks(), refreshCalendar()]);
        }}
        onReloadTask={fetchTaskDetail}
        onOpenEvent={(eid) => void openEventDetail(eid)}
      />

      <FindFreeTimeModal
        open={findFreeTimeOpen}
        onClose={() => setFindFreeTimeOpen(false)}
        onApplySlot={(gid, start, end) => openCreateEvent(start, end, gid)}
      />

      <AiQuickCreateModal
        open={aiQuickOpen}
        onClose={() => setAiQuickOpen(false)}
        onParsed={handleAiQuickParsed}
        onManualCreate={() => openCreateEvent()}
      />

      <ToastContainer />
    </>
  );
}
