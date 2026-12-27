import { describe, expect, it } from 'vitest';
import { resolveMeetingLink } from '../meetingLink';

describe('resolveMeetingLink', () => {
  it('detects supported meeting providers from direct meetingUrl', () => {
    expect(resolveMeetingLink('https://meet.google.com/abc-defg-hij')).toEqual({
      url: 'https://meet.google.com/abc-defg-hij',
      provider: 'MEET',
      label: 'Google Meet',
      fromFallbackLocation: false,
    });
    expect(resolveMeetingLink('https://us02web.zoom.us/j/123456')?.provider).toBe('ZOOM');
    expect(resolveMeetingLink('https://teams.microsoft.com/l/meetup-join/123')?.provider).toBe('TEAMS');
    expect(resolveMeetingLink('https://meet.jit.si/teamalarm')?.provider).toBe('JITSI');
    expect(resolveMeetingLink('https://company.webex.com/meet/room')?.provider).toBe('WEBEX');
    expect(resolveMeetingLink('https://example.com/call')).toEqual({
      url: 'https://example.com/call',
      provider: 'GENERIC',
      label: 'Link họp',
      fromFallbackLocation: false,
    });
  });

  it('falls back to extracting URL from location when meetingUrl is empty', () => {
    expect(resolveMeetingLink(null, 'Phòng online: https://meet.google.com/xyz-1234-abc.')).toEqual({
      url: 'https://meet.google.com/xyz-1234-abc',
      provider: 'MEET',
      label: 'Google Meet',
      fromFallbackLocation: true,
    });
  });

  it('rejects unsafe schemes like javascript: and data:', () => {
    expect(resolveMeetingLink('javascript:alert(1)')).toBeNull();
    expect(resolveMeetingLink('data:text/html,<script>alert(1)</script>')).toBeNull();
    expect(resolveMeetingLink('meet.google.com/no-scheme')).toBeNull();
    expect(resolveMeetingLink('javascript:alert(1)', 'https://zoom.us/j/999')?.url).toBe(
      'https://zoom.us/j/999',
    );
  });
});
