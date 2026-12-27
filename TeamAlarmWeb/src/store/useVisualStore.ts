import { create } from 'zustand';

export const VISUAL_STORAGE_KEY = 'teamalarm_visual_v1';

interface PersistedVisualPrefs {
  effects3dEnabled: boolean;
  reducedMotion: boolean;
}

export interface VisualState extends PersistedVisualPrefs {
  webglSupported: boolean;
  hydrated: boolean;
  setEffects3dEnabled: (enabled: boolean) => void;
  setReducedMotion: (reduced: boolean) => void;
  hydrateVisualPrefs: () => void;
}

export function shouldRender3D(state: {
  effects3dEnabled: boolean;
  reducedMotion: boolean;
  webglSupported: boolean;
}): boolean {
  return Boolean(state.effects3dEnabled && !state.reducedMotion && state.webglSupported);
}

export function detectWebGLSupport(): boolean {
  if (typeof document === 'undefined') return false;
  try {
    const canvas = document.createElement('canvas');
    const gl = canvas.getContext('webgl2') || canvas.getContext('webgl');
    return gl != null;
  } catch {
    return false;
  }
}

export function applyVisualDocumentClasses(reducedMotion: boolean): void {
  if (typeof document === 'undefined') return;
  document.documentElement.classList.toggle('ta-reduced-motion', reducedMotion);
}

function getSystemReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
  try {
    return Boolean(window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  } catch {
    return false;
  }
}

function saveVisualPrefs(prefs: PersistedVisualPrefs): void {
  if (typeof window === 'undefined' || !window.localStorage) return;
  try {
    window.localStorage.setItem(VISUAL_STORAGE_KEY, JSON.stringify(prefs));
  } catch {
    // ignore quota / private mode errors
  }
}

function readVisualPrefs(): Partial<PersistedVisualPrefs> | null {
  if (typeof window === 'undefined' || !window.localStorage) return null;
  try {
    const raw = window.localStorage.getItem(VISUAL_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<PersistedVisualPrefs>;
    if (!parsed || typeof parsed !== 'object') return null;
    return parsed;
  } catch {
    return null;
  }
}

export const useVisualStore = create<VisualState>((set, get) => ({
  effects3dEnabled: true,
  reducedMotion: false,
  webglSupported: true,
  hydrated: false,

  setEffects3dEnabled: (enabled) => {
    const next: PersistedVisualPrefs = {
      effects3dEnabled: Boolean(enabled),
      reducedMotion: get().reducedMotion,
    };
    saveVisualPrefs(next);
    set({ effects3dEnabled: next.effects3dEnabled });
  },

  setReducedMotion: (reduced) => {
    const next: PersistedVisualPrefs = {
      effects3dEnabled: get().effects3dEnabled,
      reducedMotion: Boolean(reduced),
    };
    saveVisualPrefs(next);
    applyVisualDocumentClasses(next.reducedMotion);
    set({ reducedMotion: next.reducedMotion });
  },

  hydrateVisualPrefs: () => {
    const saved = readVisualPrefs();
    const systemReduced = getSystemReducedMotion();
    const effects3dEnabled =
      saved && typeof saved.effects3dEnabled === 'boolean' ? saved.effects3dEnabled : true;
    const reducedMotion =
      saved && typeof saved.reducedMotion === 'boolean' ? saved.reducedMotion : systemReduced;
    const webglSupported =
      typeof document !== 'undefined' ? detectWebGLSupport() : get().webglSupported;
    applyVisualDocumentClasses(reducedMotion);
    set({ effects3dEnabled, reducedMotion, webglSupported, hydrated: true });
  },
}));
