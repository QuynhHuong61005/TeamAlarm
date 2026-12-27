import type { AiEventDraft, EventReminderSlot } from '../types/api';
import { EVENT_COLORS } from './permissions';
import { fromLocalInputToIsoOffset, toLocalInputValue } from './dateUtils';

export interface EventFormFields {
  title: string;
  groupId: string;
  location: string;
  meetingUrl?: string;
  description: string;
  startLocal: string;
  endLocal: string;
  color: string;
  reminders: EventReminderSlot[];
}

export function getBrowserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Ho_Chi_Minh';
  } catch {
    return 'Asia/Ho_Chi_Minh';
  }
}

export function mapAiDraftToFormFields(
  draft: AiEventDraft,
  mode: 'create' | 'detail',
  lockedGroupId?: number | null,
): EventFormFields {
  const normalizedColor = (draft.color || '').toUpperCase();
  const safeColor = EVENT_COLORS.some((hex) => hex.toUpperCase() === normalizedColor)
    ? normalizedColor
    : '#2563EB';

  const resolvedGroupId =
    mode === 'detail'
      ? lockedGroupId != null
        ? String(lockedGroupId)
        : ''
      : draft.groupId != null
        ? String(draft.groupId)
        : '';

  return {
    title: draft.title || '',
    groupId: resolvedGroupId,
    location: draft.location || '',
    meetingUrl: draft.meetingUrl || '',
    description: draft.description || '',
    startLocal: draft.startTime ? toLocalInputValue(draft.startTime) : '',
    endLocal: draft.endTime ? toLocalInputValue(draft.endTime) : '',
    color: safeColor,
    reminders: Array.isArray(draft.reminders)
      ? draft.reminders.map((r) => ({
          remindBeforeMinutes: r.remindBeforeMinutes,
          channel: r.channel || 'WEBSOCKET',
        }))
      : [],
  };
}

export function buildCurrentDraftPayload(fields: EventFormFields): Partial<AiEventDraft> {
  const startIso = fromLocalInputToIsoOffset(fields.startLocal);
  const endIso = fromLocalInputToIsoOffset(fields.endLocal);
  return {
    groupId: fields.groupId ? Number(fields.groupId) : null,
    title: fields.title.trim() || undefined,
    location: fields.location.trim() || null,
    meetingUrl: (fields.meetingUrl || '').trim() || null,
    description: fields.description.trim() || null,
    color: fields.color || '#2563EB',
    startTime: startIso || undefined,
    endTime: endIso || undefined,
    reminders: fields.reminders.map((r) => ({
      remindBeforeMinutes: r.remindBeforeMinutes,
      channel: r.channel,
    })),
  };
}
