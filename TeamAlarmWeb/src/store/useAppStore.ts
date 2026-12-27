import { create } from 'zustand';
import type {
  ActiveAlarmPayload,
  AlarmRecipientItem,
  AppConfig,
  CalendarEvent,
  CalendarViewMode,
  GroupMember,
  GroupSummary,
  NotificationItem,
  TaskItem,
  ToastMessage,
  User,
  WsConnectionStatus,
} from '../types/api';
import { getEventKey } from '../lib/recurrence';
import { getAlarmKey, getAlarmKind } from '../lib/taskUtils';

const THEME_KEY = 'teamalarm_theme';

export function getInitialTheme(): 'light' | 'dark' {
  if (typeof window === 'undefined') return 'light';
  const saved = window.localStorage.getItem(THEME_KEY);
  if (saved === 'dark' || saved === 'light') return saved;
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

export function applyDocumentTheme(theme: 'light' | 'dark'): void {
  if (typeof document === 'undefined') return;
  document.documentElement.classList.toggle('dark', theme === 'dark');
  document.documentElement.setAttribute('data-theme', theme);
  window.localStorage.setItem(THEME_KEY, theme);
}

function getDefaultViewMode(): CalendarViewMode {
  if (typeof window !== 'undefined' && window.innerWidth < 768) {
    return 'agenda';
  }
  return 'week';
}

export interface AppState {
  authChecked: boolean;
  user: User | null;
  appConfig: AppConfig;
  wsStatus: WsConnectionStatus;
  theme: 'light' | 'dark';

  groups: Map<number, GroupSummary>;
  groupMembers: Map<number, GroupMember[]>;
  groupOnlineIds: Map<number, Set<number>>;
  events: Map<string, CalendarEvent>;
  tasks: Map<number, TaskItem>;
  taskBadgeCount: number;
  showTaskDeadlinesOnCalendar: boolean;
  invitations: Array<Record<string, unknown>>;
  notifications: NotificationItem[];
  unreadCount: number;
  lastSyncAt: string | null;

  viewMode: CalendarViewMode;
  anchorDate: Date;
  showPersonal: boolean;
  includeCancelled: boolean;
  hiddenGroupIds: Set<number>;

  activeAlarms: ActiveAlarmPayload[];
  activeAlarm: ActiveAlarmPayload | null;
  eventAlarmRosters: Map<number, AlarmRecipientItem[]>;
  unvotedOpenPollCount: number;
  toasts: ToastMessage[];

  // Actions
  setAuthChecked: (checked: boolean) => void;
  setUser: (user: User | null) => void;
  setAppConfig: (cfg: AppConfig) => void;
  setWsStatus: (status: WsConnectionStatus) => void;
  toggleTheme: () => void;
  clearWorkspace: () => void;

  setGroups: (list: GroupSummary[]) => void;
  setGroupDetail: (groupId: number, members: GroupMember[], onlineIds: number[]) => void;
  updatePresence: (userId: number, online: boolean, groupIds: number[]) => void;

  replaceEvents: (list: CalendarEvent[]) => void;
  mergeEvents: (list: CalendarEvent[]) => void;
  applyEventChange: (changeType: string, ev: CalendarEvent) => void;
  setEventOptimistic: (ev: CalendarEvent) => void;
  rollbackEvent: (previous: CalendarEvent) => void;

  replaceTasks: (list: TaskItem[]) => void;
  upsertTask: (task: TaskItem) => void;
  removeTask: (taskId: number) => void;
  setTaskBadgeCount: (count: number) => void;
  setShowTaskDeadlinesOnCalendar: (show: boolean) => void;

  setInvitations: (list: Array<Record<string, unknown>>) => void;
  setNotifications: (list: NotificationItem[], unreadCount: number) => void;
  prependNotification: (n: NotificationItem) => void;
  markNotificationReadLocal: (id: number, unreadCount: number) => void;
  markAllNotificationsReadLocal: () => void;
  setLastSyncAt: (ts: string | null) => void;

  setViewMode: (mode: CalendarViewMode) => void;
  setAnchorDate: (d: Date) => void;
  setShowPersonal: (show: boolean) => void;
  setIncludeCancelled: (include: boolean) => void;
  toggleGroupVisibility: (groupId: number) => void;
  showAllSources: () => void;

  setActiveAlarm: (alarm: ActiveAlarmPayload | null) => void;
  enqueueOrUpdateAlarm: (alarm: ActiveAlarmPayload) => void;
  enqueueCatchUpAlarms: (alarms: ActiveAlarmPayload[]) => void;
  dismissAlarmByFiringId: (firingId: number, kind?: 'EVENT' | 'TASK') => void;
  updateAlarmRoster: (firingId: number, teamRoster: AlarmRecipientItem[]) => void;
  setUnvotedOpenPollCount: (count: number) => void;
  pushToast: (text: string, variant?: ToastMessage['variant']) => void;
  dismissToast: (id: string) => void;
}

export const useAppStore = create<AppState>((set, get) => ({
  authChecked: false,
  user: null,
  appConfig: { appEnv: 'development', mailEnabled: false, aiEnabled: false, version: '2.0.0' },
  wsStatus: 'DISCONNECTED',
  theme: getInitialTheme(),

  groups: new Map(),
  groupMembers: new Map(),
  groupOnlineIds: new Map(),
  events: new Map(),
  tasks: new Map(),
  taskBadgeCount: 0,
  showTaskDeadlinesOnCalendar: true,
  invitations: [],
  notifications: [],
  unreadCount: 0,
  lastSyncAt: null,

  viewMode: getDefaultViewMode(),
  anchorDate: new Date(),
  showPersonal: true,
  includeCancelled: false,
  hiddenGroupIds: new Set(),

  activeAlarms: [],
  activeAlarm: null,
  eventAlarmRosters: new Map(),
  unvotedOpenPollCount: 0,
  toasts: [],

  setAuthChecked: (authChecked) => set({ authChecked }),
  setUser: (user) => set({ user }),
  setAppConfig: (appConfig) => set({ appConfig }),
  setWsStatus: (wsStatus) => set({ wsStatus }),

  toggleTheme: () => {
    const next = get().theme === 'dark' ? 'light' : 'dark';
    applyDocumentTheme(next);
    set({ theme: next });
  },

  clearWorkspace: () =>
    set({
      user: null,
      groups: new Map(),
      groupMembers: new Map(),
      groupOnlineIds: new Map(),
      events: new Map(),
      tasks: new Map(),
      taskBadgeCount: 0,
      invitations: [],
      notifications: [],
      unreadCount: 0,
      lastSyncAt: null,
      hiddenGroupIds: new Set(),
      activeAlarms: [],
      activeAlarm: null,
      eventAlarmRosters: new Map(),
      unvotedOpenPollCount: 0,
    }),

  setGroups: (list) => {
    const next = new Map<number, GroupSummary>();
    for (const g of list) {
      next.set(Number(g.id), g);
    }
    set({ groups: next });
  },

  setGroupDetail: (groupId, members, onlineIds) => {
    const nextMembers = new Map(get().groupMembers);
    const nextOnline = new Map(get().groupOnlineIds);
    nextMembers.set(Number(groupId), members);
    nextOnline.set(Number(groupId), new Set(onlineIds.map(Number)));
    set({ groupMembers: nextMembers, groupOnlineIds: nextOnline });
  },

  updatePresence: (userId, online, groupIds) => {
    const uid = Number(userId);
    const nextOnline = new Map(get().groupOnlineIds);
    for (const gid of groupIds) {
      const id = Number(gid);
      const setCopy = new Set(nextOnline.get(id) || []);
      if (online) setCopy.add(uid);
      else setCopy.delete(uid);
      nextOnline.set(id, setCopy);
    }
    set({ groupOnlineIds: nextOnline });
  },

  replaceEvents: (list) => {
    const next = new Map<string, CalendarEvent>();
    for (const ev of list) {
      if (ev && ev.id != null) {
        next.set(getEventKey(ev), ev);
      }
    }
    set({ events: next });
  },

  mergeEvents: (list) => {
    const next = new Map(get().events);
    for (const ev of list) {
      if (!ev || ev.id == null) continue;
      const key = getEventKey(ev);
      const existing = next.get(key);
      if (!existing || Number(ev.version || 0) >= Number(existing.version || 0)) {
        next.set(key, ev);
      }
    }
    set({ events: next });
  },

  applyEventChange: (changeType, ev) => {
    if (!ev || ev.id == null) return;
    const key = getEventKey(ev);
    const next = new Map(get().events);
    if (changeType === 'DELETED') {
      next.delete(key);
      next.delete(String(ev.id));
      set({ events: next });
      return;
    }
    const existing = next.get(key);
    if (existing && changeType === 'RSVP_UPDATED') {
      next.set(key, { ...existing, version: ev.version ?? existing.version });
    } else {
      next.set(key, ev);
    }
    set({ events: next });
  },

  setEventOptimistic: (ev) => {
    const next = new Map(get().events);
    next.set(getEventKey(ev), ev);
    set({ events: next });
  },

  rollbackEvent: (previous) => {
    const next = new Map(get().events);
    next.set(getEventKey(previous), previous);
    set({ events: next });
  },

  replaceTasks: (list) => {
    const next = new Map<number, TaskItem>();
    for (const t of list) {
      if (t && t.id != null) {
        next.set(Number(t.id), t);
      }
    }
    set({ tasks: next });
  },

  upsertTask: (task) => {
    if (!task || task.id == null) return;
    const next = new Map(get().tasks);
    next.set(Number(task.id), task);
    set({ tasks: next });
  },

  removeTask: (taskId) => {
    const next = new Map(get().tasks);
    next.delete(Number(taskId));
    set({ tasks: next });
  },

  setTaskBadgeCount: (taskBadgeCount) =>
    set({ taskBadgeCount: Math.max(0, Number(taskBadgeCount) || 0) }),

  setShowTaskDeadlinesOnCalendar: (showTaskDeadlinesOnCalendar) =>
    set({ showTaskDeadlinesOnCalendar }),

  setInvitations: (invitations) => set({ invitations }),
  setNotifications: (notifications, unreadCount) => set({ notifications, unreadCount }),

  prependNotification: (n) =>
    set((s) => ({
      notifications: [n, ...s.notifications],
      unreadCount: s.unreadCount + 1,
    })),

  markNotificationReadLocal: (id, unreadCount) =>
    set((s) => ({
      notifications: s.notifications.map((n) => (n.id === id ? { ...n, read: true } : n)),
      unreadCount,
    })),

  markAllNotificationsReadLocal: () =>
    set((s) => ({
      notifications: s.notifications.map((n) => ({ ...n, read: true })),
      unreadCount: 0,
    })),

  setLastSyncAt: (lastSyncAt) => set({ lastSyncAt }),

  setViewMode: (viewMode) => set({ viewMode }),
  setAnchorDate: (anchorDate) => set({ anchorDate }),
  setShowPersonal: (showPersonal) => set({ showPersonal }),
  setIncludeCancelled: (includeCancelled) => set({ includeCancelled }),

  toggleGroupVisibility: (groupId) => {
    const next = new Set(get().hiddenGroupIds);
    const id = Number(groupId);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    set({ hiddenGroupIds: next });
  },

  showAllSources: () => set({ showPersonal: true, hiddenGroupIds: new Set() }),

  setActiveAlarm: (activeAlarm) => {
    if (!activeAlarm) {
      const rest = get().activeAlarms.slice(1);
      set({ activeAlarms: rest, activeAlarm: rest[0] ?? null });
      return;
    }
    get().enqueueOrUpdateAlarm(activeAlarm);
  },

  enqueueOrUpdateAlarm: (alarm) => {
    const kind = getAlarmKind(alarm);
    const key = getAlarmKey(alarm);
    const fid = alarm.firingId != null ? Number(alarm.firingId) : null;
    const prev = get().activeAlarms;
    let next: ActiveAlarmPayload[];
    if (fid != null) {
      const existingIdx = prev.findIndex((a) => getAlarmKey(a) === key);
      if (existingIdx >= 0) {
        const prevItem = prev[existingIdx];
        const keepPing = prevItem.triggerReason === 'PING' && alarm.triggerReason === 'CATCH_UP';
        const merged = {
          ...prevItem,
          ...alarm,
          triggerReason: keepPing ? 'PING' : alarm.triggerReason,
          pingedByFullName: keepPing
            ? prevItem.pingedByFullName
            : alarm.pingedByFullName ?? prevItem.pingedByFullName,
        } as ActiveAlarmPayload;
        if (merged.triggerReason === 'PING' && alarm.triggerReason === 'PING') {
          next = [merged, ...prev.filter((_, i) => i !== existingIdx)];
        } else {
          next = prev.map((item, i) => (i === existingIdx ? merged : item));
        }
      } else {
        next = alarm.triggerReason === 'PING' ? [alarm, ...prev] : [...prev, alarm];
      }
    } else {
      next = [...prev, alarm];
    }

    const nextRosters = new Map(get().eventAlarmRosters);
    if (kind === 'EVENT' && fid != null && 'teamRoster' in alarm && Array.isArray(alarm.teamRoster)) {
      nextRosters.set(fid, alarm.teamRoster);
    }
    set({
      activeAlarms: next,
      activeAlarm: next[0] ?? null,
      eventAlarmRosters: nextRosters,
    });
  },

  enqueueCatchUpAlarms: (alarms) => {
    if (!Array.isArray(alarms) || alarms.length === 0) return;
    for (const alarm of alarms) {
      get().enqueueOrUpdateAlarm(alarm);
    }
  },

  dismissAlarmByFiringId: (firingId, kind = 'EVENT') => {
    const targetKey = `${kind}:${Number(firingId)}`;
    const next = get().activeAlarms.filter((a) => getAlarmKey(a) !== targetKey);
    set({ activeAlarms: next, activeAlarm: next[0] ?? null });
  },

  updateAlarmRoster: (firingId, teamRoster) => {
    const fid = Number(firingId);
    const nextRosters = new Map(get().eventAlarmRosters);
    nextRosters.set(fid, teamRoster);
    const nextAlarms = get().activeAlarms.map((a) =>
      getAlarmKind(a) === 'EVENT' && Number(a.firingId) === fid ? { ...a, teamRoster } : a,
    );
    set({
      eventAlarmRosters: nextRosters,
      activeAlarms: nextAlarms,
      activeAlarm: nextAlarms[0] ?? null,
    });
  },

  setUnvotedOpenPollCount: (unvotedOpenPollCount) =>
    set({ unvotedOpenPollCount: Math.max(0, Number(unvotedOpenPollCount) || 0) }),

  pushToast: (text, variant = 'info') => {
    const id = `toast-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    set((s) => ({ toasts: [...s.toasts.slice(-3), { id, text, variant }] }));
    if (typeof window !== 'undefined') {
      window.setTimeout(() => {
        get().dismissToast(id);
      }, 4500);
    }
  },

  dismissToast: (id) => set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) })),
}));
