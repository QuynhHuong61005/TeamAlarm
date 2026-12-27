export type MeetingProvider = 'MEET' | 'ZOOM' | 'TEAMS' | 'JITSI' | 'WEBEX' | 'GENERIC';

export interface ResolvedMeetingLink {
  url: string;
  provider: MeetingProvider;
  label: string;
  fromFallbackLocation: boolean;
}

const URL_IN_TEXT_RE = /https?:\/\/[^\s<>()"']+/i;

function sanitizeHttpUrl(raw?: string | null): string | null {
  if (!raw) return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 2048) return null;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
    if (!parsed.hostname) return null;
    return trimmed;
  } catch {
    return null;
  }
}

export function detectMeetingProvider(url: string): { provider: MeetingProvider; label: string } {
  try {
    const host = new URL(url).hostname.toLowerCase();
    if (host === 'meet.google.com' || host.endsWith('.meet.google.com')) {
      return { provider: 'MEET', label: 'Google Meet' };
    }
    if (host === 'zoom.us' || host.endsWith('.zoom.us') || host === 'zoom.gov' || host.endsWith('.zoom.gov')) {
      return { provider: 'ZOOM', label: 'Zoom' };
    }
    if (
      host === 'teams.microsoft.com' ||
      host.endsWith('.teams.microsoft.com') ||
      host === 'teams.live.com'
    ) {
      return { provider: 'TEAMS', label: 'MS Teams' };
    }
    if (host === 'meet.jit.si' || host.endsWith('.jit.si')) {
      return { provider: 'JITSI', label: 'Jitsi' };
    }
    if (host === 'webex.com' || host.endsWith('.webex.com')) {
      return { provider: 'WEBEX', label: 'Webex' };
    }
  } catch {
    // ignore
  }
  return { provider: 'GENERIC', label: 'Link họp' };
}

/**
 * Xác định link họp hợp lệ (chỉ chấp nhận http/https):
 * - Ưu tiên trường `meetingUrl`
 * - Fallback: tự trích URL đầu tiên nếu người dùng dán vào ô `location`
 */
export function resolveMeetingLink(
  meetingUrl?: string | null,
  location?: string | null,
): ResolvedMeetingLink | null {
  const direct = sanitizeHttpUrl(meetingUrl);
  if (direct) {
    const { provider, label } = detectMeetingProvider(direct);
    return { url: direct, provider, label, fromFallbackLocation: false };
  }
  if (location) {
    const match = location.match(URL_IN_TEXT_RE);
    if (match) {
      const cleaned = match[0].replace(/[.,;!?]+$/, '');
      const fallback = sanitizeHttpUrl(cleaned);
      if (fallback) {
        const { provider, label } = detectMeetingProvider(fallback);
        return { url: fallback, provider, label, fromFallbackLocation: true };
      }
    }
  }
  return null;
}

export function openMeetingLinkExternal(url: string): void {
  const safe = sanitizeHttpUrl(url);
  if (!safe || typeof window === 'undefined') return;
  window.open(safe, '_blank', 'noopener,noreferrer');
}
