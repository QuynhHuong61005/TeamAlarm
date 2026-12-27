import type { AlarmSoundPreset } from '../types/api';

let sharedAudioCtx: AudioContext | null = null;

function ensureAudioContext(): AudioContext | null {
  if (typeof window === 'undefined') return null;
  const AudioCtor =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtor) return null;
  if (!sharedAudioCtx) {
    sharedAudioCtx = new AudioCtor();
  }
  return sharedAudioCtx;
}

export function unlockAudio(): void {
  try {
    const ctx = ensureAudioContext();
    if (ctx && ctx.state === 'suspended') {
      ctx.resume().catch(() => {});
    }
  } catch {
    // ignore
  }
}

interface ToneSpec {
  freq: number;
  startOffset: number;
  duration: number;
  type: OscillatorType;
  peakFactor?: number;
}

const SOUND_PATTERNS: Record<AlarmSoundPreset, ToneSpec[]> = {
  CHIME: [
    { freq: 880, startOffset: 0, duration: 0.2, type: 'sine' },
    { freq: 1174.66, startOffset: 0.22, duration: 0.2, type: 'sine' },
    { freq: 880, startOffset: 0.44, duration: 0.2, type: 'sine' },
    { freq: 1318.51, startOffset: 0.66, duration: 0.28, type: 'sine' },
  ],
  GENTLE: [
    { freq: 523.25, startOffset: 0, duration: 0.35, type: 'sine', peakFactor: 0.7 },
    { freq: 659.25, startOffset: 0.3, duration: 0.4, type: 'sine', peakFactor: 0.7 },
    { freq: 783.99, startOffset: 0.62, duration: 0.5, type: 'sine', peakFactor: 0.65 },
  ],
  CLASSIC: [
    { freq: 1046.5, startOffset: 0, duration: 0.12, type: 'square', peakFactor: 0.55 },
    { freq: 1046.5, startOffset: 0.18, duration: 0.12, type: 'square', peakFactor: 0.55 },
    { freq: 1046.5, startOffset: 0.5, duration: 0.12, type: 'square', peakFactor: 0.55 },
    { freq: 1046.5, startOffset: 0.68, duration: 0.12, type: 'square', peakFactor: 0.55 },
  ],
  URGENT: [
    { freq: 987.77, startOffset: 0, duration: 0.11, type: 'sawtooth', peakFactor: 0.65 },
    { freq: 1318.51, startOffset: 0.13, duration: 0.11, type: 'sawtooth', peakFactor: 0.65 },
    { freq: 987.77, startOffset: 0.26, duration: 0.11, type: 'sawtooth', peakFactor: 0.65 },
    { freq: 1318.51, startOffset: 0.39, duration: 0.11, type: 'sawtooth', peakFactor: 0.65 },
    { freq: 1567.98, startOffset: 0.54, duration: 0.22, type: 'sawtooth', peakFactor: 0.7 },
  ],
  DIGITAL: [
    { freq: 1480, startOffset: 0, duration: 0.08, type: 'triangle', peakFactor: 0.9 },
    { freq: 1480, startOffset: 0.12, duration: 0.08, type: 'triangle', peakFactor: 0.9 },
    { freq: 1760, startOffset: 0.28, duration: 0.12, type: 'triangle', peakFactor: 0.9 },
    { freq: 1480, startOffset: 0.52, duration: 0.08, type: 'triangle', peakFactor: 0.9 },
    { freq: 1760, startOffset: 0.64, duration: 0.16, type: 'triangle', peakFactor: 0.9 },
  ],
};

export function playAlarmChime(
  preset: AlarmSoundPreset = 'CHIME',
  volumePercent = 80,
): void {
  try {
    const clampedVol = Math.max(0, Math.min(100, Number(volumePercent) || 0));
    if (clampedVol <= 0) return;

    const ctx = ensureAudioContext();
    if (!ctx) return;
    if (ctx.state === 'suspended') {
      ctx.resume().catch(() => {});
    }
    const now = ctx.currentTime;
    const baseGain = 0.22 * (clampedVol / 100);
    const notes = SOUND_PATTERNS[preset] || SOUND_PATTERNS.CHIME;

    notes.forEach((n) => {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      const peak = Math.max(0.005, baseGain * (n.peakFactor ?? 1));
      osc.type = n.type;
      osc.frequency.setValueAtTime(n.freq, now + n.startOffset);
      gain.gain.setValueAtTime(0.001, now + n.startOffset);
      gain.gain.exponentialRampToValueAtTime(peak, now + n.startOffset + 0.02);
      gain.gain.exponentialRampToValueAtTime(0.001, now + n.startOffset + n.duration);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + n.startOffset);
      osc.stop(now + n.startOffset + n.duration + 0.02);
    });
  } catch {
    // ignore audio errors
  }
}

export async function requestBrowserNotificationPermission(): Promise<NotificationPermission | 'unsupported'> {
  if (typeof window === 'undefined' || !('Notification' in window)) {
    return 'unsupported';
  }
  unlockAudio();
  if (Notification.permission === 'granted') return 'granted';
  try {
    return await Notification.requestPermission();
  } catch {
    return Notification.permission;
  }
}

export function showBrowserNotification(title: string, body: string): void {
  if (typeof window === 'undefined' || !('Notification' in window)) return;
  if (Notification.permission !== 'granted') return;
  try {
    new Notification(title, { body });
  } catch {
    // ignore
  }
}
