import { describe, expect, it, vi } from 'vitest';
import { performEventTimeChange } from '../eventActions';
import { WsApiError } from '../wsClient';
import { useAppStore } from '../../store/useAppStore';
import type { CalendarEvent } from '../../types/api';

const baseEvent: CalendarEvent = {
  id: 55,
  groupId: 7,
  groupName: 'Nhóm Demo',
  createdBy: 1,
  title: 'Họp kéo thả',
  description: 'Chi tiết',
  location: 'P201',
  color: '#2563EB',
  startTime: '2026-12-26T09:00:00+07:00',
  endTime: '2026-12-26T10:00:00+07:00',
  status: 'SCHEDULED',
  version: 2,
};

describe('eventActions performEventTimeChange', () => {
  it('omits reminders field in EVENT_UPDATE payload on drag move', async () => {
    useAppStore.getState().replaceEvents([baseEvent]);
    const updatedServerEvent: CalendarEvent = {
      ...baseEvent,
      startTime: '2026-12-26T11:00:00+07:00',
      endTime: '2026-12-26T12:00:00+07:00',
      version: 3,
    };

    const requestMock = vi.fn().mockResolvedValue({
      ok: true,
      data: { event: updatedServerEvent },
    });

    const result = await performEventTimeChange(
      baseEvent,
      new Date('2026-12-26T11:00:00+07:00'),
      new Date('2026-12-26T12:00:00+07:00'),
      { request: requestMock },
      useAppStore.getState(),
    );

    expect(result.ok).toBe(true);
    expect(requestMock).toHaveBeenCalledTimes(1);
    const [action, payload] = requestMock.mock.calls[0];
    expect(action).toBe('EVENT_UPDATE');
    expect('reminders' in payload).toBe(false);
    expect(payload.expectedVersion).toBe(2);
    expect(useAppStore.getState().events.get('55')?.version).toBe(3);
  });

  it('rolls back event and fetches latest detail on VERSION_CONFLICT', async () => {
    useAppStore.getState().replaceEvents([baseEvent]);
    const serverLatest: CalendarEvent = {
      ...baseEvent,
      title: 'Đã sửa bởi thành viên khác',
      startTime: '2026-12-26T14:00:00+07:00',
      endTime: '2026-12-26T15:00:00+07:00',
      version: 3,
    };

    const requestMock = vi
      .fn()
      .mockRejectedValueOnce(
        new WsApiError({ code: 'VERSION_CONFLICT', message: 'Xung đột phiên bản' }),
      )
      .mockResolvedValueOnce({
        ok: true,
        data: { event: serverLatest },
      });

    const result = await performEventTimeChange(
      baseEvent,
      new Date('2026-12-26T11:00:00+07:00'),
      new Date('2026-12-26T12:00:00+07:00'),
      { request: requestMock },
      useAppStore.getState(),
    );

    expect(result.ok).toBe(false);
    expect(result.conflict).toBe(true);
    expect(requestMock).toHaveBeenNthCalledWith(2, 'EVENT_DETAIL', { eventId: 55 });
    const stored = useAppStore.getState().events.get('55');
    expect(stored?.version).toBe(3);
    expect(stored?.title).toBe('Đã sửa bởi thành viên khác');
    expect(stored?.startTime).toBe('2026-12-26T14:00:00+07:00');
  });
});
