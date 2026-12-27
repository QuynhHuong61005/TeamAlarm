import { beforeEach, describe, expect, it, vi } from 'vitest';
import { computeEventFocusMinutes, FOCUS_STORAGE_KEY, useFocusStore } from '../../store/useFocusStore';
import type { CalendarEvent } from '../../types/api';

function createMemoryStorage() {
  const store = new Map<string, string>();
  return {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => {
      store.set(k, v);
    },
    removeItem: (k: string) => {
      store.delete(k);
    },
    clear: () => store.clear(),
  };
}

describe('useFocusStore', () => {
  const storage = createMemoryStorage();

  beforeEach(() => {
    storage.clear();
    vi.stubGlobal('window', { localStorage: storage });
    useFocusStore.getState().stopFocus();
  });

  it('starts, pauses, resumes, extends, and persists across reload', () => {
    useFocusStore.getState().startFocus({
      durationMinutes: 25,
      title: 'Deep work API',
      linkedTaskId: 42,
    });
    expect(useFocusStore.getState().status).toBe('RUNNING');
    expect(useFocusStore.getState().linkedTaskId).toBe(42);
    expect(storage.getItem(FOCUS_STORAGE_KEY)).toBeTruthy();

    useFocusStore.getState().extendMinutes(5);
    expect(useFocusStore.getState().durationSeconds).toBe(30 * 60);

    useFocusStore.getState().pauseFocus();
    expect(useFocusStore.getState().status).toBe('PAUSED');

    useFocusStore.getState().resumeFocus();
    expect(useFocusStore.getState().status).toBe('RUNNING');
  });

  it('transitions to COMPLETED on hydrate when endsAtEpochMs has already passed', () => {
    storage.setItem(
      FOCUS_STORAGE_KEY,
      JSON.stringify({
        status: 'RUNNING',
        durationSeconds: 1500,
        remainingSeconds: 120,
        endsAtEpochMs: 1_000_000,
        title: 'Write report',
        linkedEventId: null,
        linkedTaskId: 9,
        quietToasts: true,
        isBreak: false,
      }),
    );
    useFocusStore.getState().hydrateFromStorage(1_500_000);
    expect(useFocusStore.getState().status).toBe('COMPLETED');
    expect(useFocusStore.getState().remainingSeconds).toBe(0);
    expect(useFocusStore.getState().linkedTaskId).toBe(9);
  });

  it('computes event focus duration clamped between 15 and 120 minutes', () => {
    const ev: CalendarEvent = {
      id: 1,
      createdBy: 1,
      title: 'Long Workshop',
      color: '#2563EB',
      startTime: '2026-12-27T09:00:00+07:00',
      endTime: '2026-12-27T12:00:00+07:00',
      status: 'SCHEDULED',
      version: 1,
    };
    expect(computeEventFocusMinutes(ev, new Date('2026-12-27T11:20:00+07:00'))).toBe(40);
    expect(computeEventFocusMinutes(ev, new Date('2026-12-27T11:55:00+07:00'))).toBe(15);
    expect(computeEventFocusMinutes(ev, new Date('2026-12-27T08:00:00+07:00'))).toBe(120);
  });
});
