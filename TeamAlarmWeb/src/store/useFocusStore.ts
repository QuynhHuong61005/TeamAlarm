import { create } from 'zustand';
import type { CalendarEvent } from '../types/api';

export const FOCUS_STORAGE_KEY = 'teamalarm_focus_v1';

export type FocusStatus = 'IDLE' | 'RUNNING' | 'PAUSED' | 'COMPLETED';

export interface StartFocusInput {
  durationMinutes: number;
  title?: string;
  linkedEventId?: number | null;
  linkedTaskId?: number | null;
  isBreak?: boolean;
}

interface PersistedFocusState {
  status: FocusStatus;
  durationSeconds: number;
  remainingSeconds: number;
  endsAtEpochMs: number | null;
  title: string;
  linkedEventId: number | null;
  linkedTaskId: number | null;
  quietToasts: boolean;
  isBreak: boolean;
}

export interface FocusState extends PersistedFocusState {
  zenOpen: boolean;
  setZenOpen: (open: boolean) => void;
  startFocus: (input: StartFocusInput) => void;
  pauseFocus: () => void;
  resumeFocus: () => void;
  extendMinutes: (minutes: number) => void;
  stopFocus: () => void;
  dismissCompleted: () => void;
  toggleQuietToasts: () => void;
  tick: (nowMs?: number) => boolean;
  hydrateFromStorage: (nowMs?: number) => void;
}

const DEFAULT_FOCUS: PersistedFocusState = {
  status: 'IDLE',
  durationSeconds: 25 * 60,
  remainingSeconds: 25 * 60,
  endsAtEpochMs: null,
  title: 'Phiên tập trung',
  linkedEventId: null,
  linkedTaskId: null,
  quietToasts: true,
  isBreak: false,
};

function saveToStorage(state: PersistedFocusState): void {
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    if (state.status === 'IDLE') {
      window.localStorage.removeItem(FOCUS_STORAGE_KEY);
      return;
    }
    window.localStorage.setItem(FOCUS_STORAGE_KEY, JSON.stringify(state));
  } catch {
    // ignore storage quota / privacy mode errors
  }
}

function readFromStorage(): PersistedFocusState | null {
  if (typeof window === 'undefined' || !window.localStorage) return null;
  try {
    const raw = window.localStorage.getItem(FOCUS_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<PersistedFocusState>;
    if (!parsed || typeof parsed.status !== 'string') return null;
    return {
      ...DEFAULT_FOCUS,
      ...parsed,
      durationSeconds: Math.max(60, Number(parsed.durationSeconds) || 25 * 60),
      remainingSeconds: Math.max(0, Number(parsed.remainingSeconds) || 0),
      endsAtEpochMs: typeof parsed.endsAtEpochMs === 'number' ? parsed.endsAtEpochMs : null,
      quietToasts: parsed.quietToasts !== false,
      isBreak: Boolean(parsed.isBreak),
    };
  } catch {
    return null;
  }
}

export function computeEventFocusMinutes(event: CalendarEvent, now: Date = new Date()): number {
  const startMs = new Date(event.startTime).getTime();
  const endMs = new Date(event.endTime).getTime();
  const nowMs = now.getTime();
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs <= startMs) return 25;

  let rawMin: number;
  if (startMs <= nowMs && endMs > nowMs) {
    rawMin = Math.ceil((endMs - nowMs) / 60_000);
  } else {
    rawMin = Math.round((endMs - startMs) / 60_000);
  }
  return Math.max(15, Math.min(120, rawMin));
}

export const useFocusStore = create<FocusState>((set, get) => ({
  ...DEFAULT_FOCUS,
  zenOpen: false,

  setZenOpen: (zenOpen) => set({ zenOpen }),

  startFocus: ({ durationMinutes, title, linkedEventId, linkedTaskId, isBreak }) => {
    const safeMin = Math.max(1, Math.min(180, Math.round(durationMinutes)));
    const durationSeconds = safeMin * 60;
    const next: PersistedFocusState = {
      status: 'RUNNING',
      durationSeconds,
      remainingSeconds: durationSeconds,
      endsAtEpochMs: Date.now() + durationSeconds * 1000,
      title: (title || '').trim() || (isBreak ? 'Nghỉ ngắn' : 'Phiên tập trung'),
      linkedEventId: linkedEventId ?? null,
      linkedTaskId: linkedTaskId ?? null,
      quietToasts: get().quietToasts,
      isBreak: Boolean(isBreak),
    };
    saveToStorage(next);
    set(next);
  },

  pauseFocus: () => {
    const st = get();
    if (st.status !== 'RUNNING') return;
    const remainingSeconds =
      st.endsAtEpochMs != null
        ? Math.max(0, Math.ceil((st.endsAtEpochMs - Date.now()) / 1000))
        : st.remainingSeconds;
    const next: PersistedFocusState = {
      status: remainingSeconds === 0 ? 'COMPLETED' : 'PAUSED',
      durationSeconds: st.durationSeconds,
      remainingSeconds,
      endsAtEpochMs: null,
      title: st.title,
      linkedEventId: st.linkedEventId,
      linkedTaskId: st.linkedTaskId,
      quietToasts: st.quietToasts,
      isBreak: st.isBreak,
    };
    saveToStorage(next);
    set(next);
  },

  resumeFocus: () => {
    const st = get();
    if (st.status !== 'PAUSED') return;
    if (st.remainingSeconds <= 0) {
      get().stopFocus();
      return;
    }
    const next: PersistedFocusState = {
      status: 'RUNNING',
      durationSeconds: st.durationSeconds,
      remainingSeconds: st.remainingSeconds,
      endsAtEpochMs: Date.now() + st.remainingSeconds * 1000,
      title: st.title,
      linkedEventId: st.linkedEventId,
      linkedTaskId: st.linkedTaskId,
      quietToasts: st.quietToasts,
      isBreak: st.isBreak,
    };
    saveToStorage(next);
    set(next);
  },

  extendMinutes: (minutes) => {
    const st = get();
    if (st.status !== 'RUNNING' && st.status !== 'PAUSED') return;
    const addSec = Math.max(1, Math.round(minutes)) * 60;
    const nextDuration = st.durationSeconds + addSec;
    const nextEnds =
      st.status === 'RUNNING'
        ? Math.max(Date.now(), st.endsAtEpochMs ?? Date.now()) + addSec * 1000
        : null;
    const nextRemaining =
      st.status === 'RUNNING' && nextEnds != null
        ? Math.ceil((nextEnds - Date.now()) / 1000)
        : st.remainingSeconds + addSec;
    const next: PersistedFocusState = {
      status: st.status,
      durationSeconds: nextDuration,
      remainingSeconds: nextRemaining,
      endsAtEpochMs: nextEnds,
      title: st.title,
      linkedEventId: st.linkedEventId,
      linkedTaskId: st.linkedTaskId,
      quietToasts: st.quietToasts,
      isBreak: st.isBreak,
    };
    saveToStorage(next);
    set(next);
  },

  stopFocus: () => {
    const next: PersistedFocusState = { ...DEFAULT_FOCUS, quietToasts: get().quietToasts };
    saveToStorage(next);
    set({ ...next, zenOpen: false });
  },

  dismissCompleted: () => {
    get().stopFocus();
  },

  toggleQuietToasts: () => {
    const st = get();
    const next: PersistedFocusState = {
      status: st.status,
      durationSeconds: st.durationSeconds,
      remainingSeconds: st.remainingSeconds,
      endsAtEpochMs: st.endsAtEpochMs,
      title: st.title,
      linkedEventId: st.linkedEventId,
      linkedTaskId: st.linkedTaskId,
      quietToasts: !st.quietToasts,
      isBreak: st.isBreak,
    };
    saveToStorage(next);
    set({ quietToasts: next.quietToasts });
  },

  tick: (nowMs = Date.now()) => {
    const st = get();
    if (st.status !== 'RUNNING' || st.endsAtEpochMs == null) return false;
    const remaining = Math.max(0, Math.ceil((st.endsAtEpochMs - nowMs) / 1000));
    if (remaining <= 0) {
      const next: PersistedFocusState = {
        status: 'COMPLETED',
        durationSeconds: st.durationSeconds,
        remainingSeconds: 0,
        endsAtEpochMs: null,
        title: st.title,
        linkedEventId: st.linkedEventId,
        linkedTaskId: st.linkedTaskId,
        quietToasts: st.quietToasts,
        isBreak: st.isBreak,
      };
      saveToStorage(next);
      set(next);
      return true;
    }
    if (remaining !== st.remainingSeconds) {
      set({ remainingSeconds: remaining });
    }
    return false;
  },

  hydrateFromStorage: (nowMs = Date.now()) => {
    const saved = readFromStorage();
    if (!saved) return;
    if (saved.status === 'RUNNING' && saved.endsAtEpochMs != null) {
      const remaining = Math.max(0, Math.ceil((saved.endsAtEpochMs - nowMs) / 1000));
      if (remaining <= 0) {
        const completed: PersistedFocusState = {
          ...saved,
          status: 'COMPLETED',
          remainingSeconds: 0,
          endsAtEpochMs: null,
        };
        saveToStorage(completed);
        set(completed);
        return;
      }
      set({ ...saved, remainingSeconds: remaining });
      return;
    }
    set(saved);
  },
}));
