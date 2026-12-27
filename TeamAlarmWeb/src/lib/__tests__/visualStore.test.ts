import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  shouldRender3D,
  useVisualStore,
  VISUAL_STORAGE_KEY,
} from '../../store/useVisualStore';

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

describe('shouldRender3D', () => {
  it('returns true only when 3D is enabled, reduced motion is off, and WebGL is supported', () => {
    expect(
      shouldRender3D({ effects3dEnabled: true, reducedMotion: false, webglSupported: true }),
    ).toBe(true);
    expect(
      shouldRender3D({ effects3dEnabled: false, reducedMotion: false, webglSupported: true }),
    ).toBe(false);
    expect(
      shouldRender3D({ effects3dEnabled: true, reducedMotion: true, webglSupported: true }),
    ).toBe(false);
    expect(
      shouldRender3D({ effects3dEnabled: true, reducedMotion: false, webglSupported: false }),
    ).toBe(false);
  });
});

describe('useVisualStore', () => {
  const storage = createMemoryStorage();

  beforeEach(() => {
    storage.clear();
    vi.stubGlobal('window', {
      localStorage: storage,
      matchMedia: () => ({ matches: false }),
    });
    vi.stubGlobal('document', undefined);
    useVisualStore.setState({
      effects3dEnabled: true,
      reducedMotion: false,
      webglSupported: true,
      hydrated: false,
    });
  });

  it('persists toggling effects3dEnabled and reducedMotion and re-hydrates cleanly', () => {
    useVisualStore.getState().setEffects3dEnabled(false);
    useVisualStore.getState().setReducedMotion(true);

    const raw = storage.getItem(VISUAL_STORAGE_KEY);
    expect(raw).not.toBeNull();
    expect(JSON.parse(raw!)).toEqual({
      effects3dEnabled: false,
      reducedMotion: true,
    });

    // Reset memory state and hydrate back from storage
    useVisualStore.setState({
      effects3dEnabled: true,
      reducedMotion: false,
      hydrated: false,
    });
    useVisualStore.getState().hydrateVisualPrefs();

    const st = useVisualStore.getState();
    expect(st.effects3dEnabled).toBe(false);
    expect(st.reducedMotion).toBe(true);
    expect(st.hydrated).toBe(true);
  });

  it('defaults reducedMotion to OS preference when storage is empty', () => {
    vi.stubGlobal('window', {
      localStorage: storage,
      matchMedia: (query: string) => ({
        matches: query.includes('prefers-reduced-motion'),
      }),
    });

    useVisualStore.getState().hydrateVisualPrefs();
    expect(useVisualStore.getState().reducedMotion).toBe(true);
    expect(useVisualStore.getState().effects3dEnabled).toBe(true);
    expect(shouldRender3D(useVisualStore.getState())).toBe(false);
  });
});
