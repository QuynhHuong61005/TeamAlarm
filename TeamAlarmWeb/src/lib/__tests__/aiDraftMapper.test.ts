import { describe, expect, it } from 'vitest';
import { buildCurrentDraftPayload, mapAiDraftToFormFields } from '../aiDraftMapper';
import { toLocalInputValue } from '../dateUtils';
import type { AiEventDraft } from '../../types/api';

const sampleDraft: AiEventDraft = {
  groupId: 7,
  groupName: 'Đồ án Mạng',
  title: 'Họp nhóm Mạng',
  description: 'Review kiến trúc',
  location: 'B204',
  color: '#10b981',
  startTime: '2026-12-31T19:00:00+07:00',
  endTime: '2026-12-31T20:00:00+07:00',
  reminders: [{ remindBeforeMinutes: 30, channel: 'WEBSOCKET' }],
};

describe('aiDraftMapper', () => {
  it('maps AI draft to form fields in create mode', () => {
    const mapped = mapAiDraftToFormFields(sampleDraft, 'create');
    expect(mapped.groupId).toBe('7');
    expect(mapped.title).toBe('Họp nhóm Mạng');
    expect(mapped.location).toBe('B204');
    expect(mapped.description).toBe('Review kiến trúc');
    expect(mapped.color).toBe('#10B981');
    expect(mapped.startLocal).toBe(toLocalInputValue(sampleDraft.startTime));
    expect(mapped.endLocal).toBe(toLocalInputValue(sampleDraft.endTime));
    expect(mapped.reminders).toEqual([{ remindBeforeMinutes: 30, channel: 'WEBSOCKET' }]);
  });

  it('locks groupId to original event in detail mode and falls back invalid color', () => {
    const mapped = mapAiDraftToFormFields(
      { ...sampleDraft, groupId: 99, color: '#NOTHEX', location: null },
      'detail',
      3,
    );
    expect(mapped.groupId).toBe('3');
    expect(mapped.color).toBe('#2563EB');
    expect(mapped.location).toBe('');
  });

  it('locks groupId to empty string for personal event in detail mode', () => {
    const mapped = mapAiDraftToFormFields({ ...sampleDraft, groupId: 5 }, 'detail', null);
    expect(mapped.groupId).toBe('');
  });

  it('builds currentDraft payload from form fields', () => {
    const payload = buildCurrentDraftPayload({
      title: '  Họp Sprint  ',
      groupId: '4',
      location: 'C102',
      meetingUrl: ' https://meet.google.com/abc-defg-hij ',
      description: '',
      startLocal: '2026-12-31T19:00',
      endLocal: '2026-12-31T20:30',
      color: '#7C3AED',
      reminders: [{ remindBeforeMinutes: 15, channel: 'WEBSOCKET' }],
    });
    expect(payload.groupId).toBe(4);
    expect(payload.title).toBe('Họp Sprint');
    expect(payload.location).toBe('C102');
    expect(payload.meetingUrl).toBe('https://meet.google.com/abc-defg-hij');
    expect(payload.description).toBeNull();
    expect(payload.startTime).toContain('2026-12-31T19:00:00');
    expect(payload.endTime).toContain('2026-12-31T20:30:00');
    expect(payload.reminders).toHaveLength(1);
  });
});
