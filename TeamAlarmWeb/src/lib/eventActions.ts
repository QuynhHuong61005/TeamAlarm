import type { CalendarEvent, RecurrenceEditScope } from '../types/api';
import { toIsoWithLocalOffset } from './dateUtils';
import { WsApiError } from './wsClient';
import type { AppState } from '../store/useAppStore';

export interface EventWsRequester {
  request<T = Record<string, unknown>>(
    action: string,
    payload?: Record<string, unknown>,
  ): Promise<{ ok: boolean; data: T; serverTime?: string }>;
}

export interface TimeChangeResult {
  ok: boolean;
  conflict?: boolean;
  errorMessage?: string;
  event?: CalendarEvent;
}

/**
 * Cập nhật thời gian (kéo-thả / kéo mép đổi thời lượng) có Optimistic UI + Rollback khi xung đột.
 * QUAN TRỌNG: KHÔNG truyền trường `reminders` để backend giữ nguyên toàn bộ mốc nhắc nhở hiện có
 * và tự động tính lại `remind_at` theo giờ mới.
 */
export async function performEventTimeChange(
  previousEvent: CalendarEvent,
  nextStart: Date,
  nextEnd: Date,
  client: EventWsRequester,
  store: Pick<AppState, 'setEventOptimistic' | 'rollbackEvent' | 'pushToast' | 'setLastSyncAt'>,
  recurrenceOptions?: { editScope?: RecurrenceEditScope; occurrenceStart?: string | null },
): Promise<TimeChangeResult> {
  const startIso = toIsoWithLocalOffset(nextStart);
  const endIso = toIsoWithLocalOffset(nextEnd);

  if (startIso === previousEvent.startTime && endIso === previousEvent.endTime) {
    return { ok: true, event: previousEvent };
  }

  const optimistic: CalendarEvent = {
    ...previousEvent,
    startTime: startIso,
    endTime: endIso,
  };
  store.setEventOptimistic(optimistic);

  const payload: Record<string, unknown> = {
    id: previousEvent.id,
    expectedVersion: previousEvent.version,
    title: previousEvent.title,
    description: previousEvent.description ?? null,
    location: previousEvent.location ?? null,
    color: previousEvent.color,
    startTime: startIso,
    endTime: endIso,
    status: previousEvent.status,
  };
  if (recurrenceOptions?.editScope) {
    payload.editScope = recurrenceOptions.editScope;
  }
  if (recurrenceOptions?.occurrenceStart) {
    payload.occurrenceStart = recurrenceOptions.occurrenceStart;
  }

  try {
    const resp = await client.request<{ event: CalendarEvent }>('EVENT_UPDATE', payload);
    const saved = resp.data.event;
    if (saved) {
      store.setEventOptimistic(saved);
    }
    if (resp.serverTime) {
      store.setLastSyncAt(resp.serverTime);
    }
    return { ok: true, event: saved };
  } catch (err) {
    store.rollbackEvent(previousEvent);

    const isConflict = err instanceof WsApiError && err.code === 'VERSION_CONFLICT';
    if (isConflict) {
      try {
        const detailResp = await client.request<{ event: CalendarEvent }>('EVENT_DETAIL', {
          eventId: previousEvent.id,
        });
        if (detailResp.data.event) {
          store.setEventOptimistic(detailResp.data.event);
        }
      } catch {
        // ignore secondary fetch failure, rollback already restored previous
      }
      store.pushToast(
        'Lịch vừa được thành viên khác cập nhật. Đã hoàn tác và nạp bản mới nhất.',
        'warning',
      );
      return { ok: false, conflict: true, errorMessage: err.message };
    }

    const msg = err instanceof Error ? err.message : 'Không thể cập nhật thời gian sự kiện';
    store.pushToast(msg, 'error');
    return { ok: false, errorMessage: msg };
  }
}
