export class ApiRequestError extends Error {
  readonly code: string;
  readonly status: number;
  readonly details?: Record<string, unknown> | null;

  constructor(code: string, message: string, status: number, details?: Record<string, unknown> | null) {
    super(message);
    this.name = 'ApiRequestError';
    this.code = code;
    this.status = status;
    this.details = details;
  }
}

interface ApiEnvelope<T> {
  ok: boolean;
  data?: T;
  error?: {
    code?: string;
    message?: string;
    details?: Record<string, unknown> | null;
  };
  serverTime?: string;
}

async function requestJson<T>(url: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  const res = await fetch(url, {
    ...init,
    credentials: 'same-origin',
    headers,
  });

  const payload = (await res.json().catch(() => null)) as ApiEnvelope<T> | null;
  if (!res.ok) {
    throw new ApiRequestError(
      payload?.error?.code || 'HTTP_ERROR',
      payload?.error?.message || `Yêu cầu thất bại (${res.status})`,
      res.status,
      payload?.error?.details,
    );
  }
  if (payload && 'ok' in payload) {
    if (!payload.ok) {
      throw new ApiRequestError(
        payload.error?.code || 'UNKNOWN_ERROR',
        payload.error?.message || 'Đã có lỗi xảy ra',
        res.status,
        payload.error?.details,
      );
    }
    return payload.data as T;
  }
  return payload as T;
}

import type {
  AiActionItemsResponse,
  AiBriefingResponse,
  AiParseEventRequest,
  AiParseEventResponse,
  AppConfig,
  CalendarFeedSettings,
  GroupMember,
  GroupSummary,
  IcsImportCommitResult,
  IcsImportPreviewResult,
  InviteLinkPreview,
  User,
  UserPreferences,
} from '../types/api';

export const apiClient = {
  getConfig(): Promise<AppConfig> {
    return requestJson<AppConfig>('/api/config');
  },

  getMe(): Promise<{ user: User }> {
    return requestJson<{ user: User }>('/api/auth/me');
  },

  login(body: { usernameOrEmail: string; password: string }): Promise<{ user: User; expiresAtEpochSec: number }> {
    return requestJson('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  register(body: {
    fullName: string;
    username: string;
    email: string;
    password: string;
  }): Promise<{ user: User; expiresAtEpochSec: number }> {
    return requestJson('/api/auth/register', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  changePassword(
    body: { oldPassword: string; newPassword: string },
    wsSessionId?: string | null,
  ): Promise<{ user: User; expiresAtEpochSec: number }> {
    const headers: Record<string, string> = {};
    if (wsSessionId) {
      headers['X-WS-Session-Id'] = wsSessionId;
    }
    return requestJson('/api/auth/change-password', {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
    });
  },

  logout(): Promise<{ loggedOut: boolean }> {
    return requestJson('/api/auth/logout', { method: 'POST' });
  },

  forgotPassword(body: {
    usernameOrEmail: string;
  }): Promise<{ message: string; cooldownSeconds: number; otpTtlMinutes: number }> {
    return requestJson('/api/auth/forgot-password', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  resetPassword(body: {
    usernameOrEmail: string;
    otp: string;
    newPassword: string;
  }): Promise<{ reset: boolean }> {
    return requestJson('/api/auth/reset-password', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  uploadAvatar(file: Blob, filename = 'avatar.png'): Promise<{ user: User }> {
    const formData = new FormData();
    formData.append('file', file, filename);
    return requestJson('/api/users/me/avatar', {
      method: 'POST',
      body: formData,
    });
  },

  deleteAvatar(): Promise<{ user: User }> {
    return requestJson('/api/users/me/avatar', {
      method: 'DELETE',
    });
  },

  parseEventWithAi(body: AiParseEventRequest, signal?: AbortSignal): Promise<AiParseEventResponse> {
    return requestJson<AiParseEventResponse>('/api/ai/parse-event', {
      method: 'POST',
      body: JSON.stringify(body),
      signal,
    });
  },

  previewInviteLink(code: string): Promise<InviteLinkPreview> {
    return requestJson<InviteLinkPreview>(`/api/invite-links/${encodeURIComponent(code.trim())}`);
  },

  joinByInviteCode(code: string): Promise<{ group: GroupSummary; member: GroupMember; alreadyMember: boolean }> {
    return requestJson(`/api/invite-links/${encodeURIComponent(code.trim())}/join`, {
      method: 'POST',
    });
  },

  getExportIcsUrl(params: { scope?: 'ALL' | 'PERSONAL' | 'GROUP'; groupId?: number | null; eventId?: number | null }): string {
    const qs = new URLSearchParams();
    if (params.eventId != null) {
      qs.set('eventId', String(params.eventId));
    } else if (params.scope) {
      qs.set('scope', params.scope);
      if (params.scope === 'GROUP' && params.groupId != null) {
        qs.set('groupId', String(params.groupId));
      }
    }
    return `/api/calendar/export.ics?${qs.toString()}`;
  },

  previewIcsImport(file: File, targetGroupId: number | null, timezone: string): Promise<IcsImportPreviewResult> {
    const fd = new FormData();
    fd.append('file', file, file.name);
    if (targetGroupId != null) fd.append('targetGroupId', String(targetGroupId));
    fd.append('timezone', timezone);
    return requestJson<IcsImportPreviewResult>('/api/calendar/import/preview', {
      method: 'POST',
      body: fd,
    });
  },

  commitIcsImport(body: {
    targetGroupId: number | null;
    items: Array<{
      title: string;
      description?: string | null;
      location?: string | null;
      startTime: string;
      endTime: string;
      recurrenceRule?: string | null;
      reminders: number[];
    }>;
  }): Promise<IcsImportCommitResult> {
    return requestJson<IcsImportCommitResult>('/api/calendar/import/commit', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  getCalendarFeedSettings(): Promise<CalendarFeedSettings> {
    return requestJson<CalendarFeedSettings>('/api/calendar/feed-settings');
  },

  rotateCalendarFeed(body: { includePersonal?: boolean; includeGroups?: boolean } = {}): Promise<CalendarFeedSettings> {
    return requestJson<CalendarFeedSettings>('/api/calendar/feed-settings/rotate', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  updateCalendarFeedSettings(body: {
    enabled: boolean;
    includePersonal: boolean;
    includeGroups: boolean;
  }): Promise<CalendarFeedSettings> {
    return requestJson<CalendarFeedSettings>('/api/calendar/feed-settings', {
      method: 'PUT',
      body: JSON.stringify(body),
    });
  },

  revokeCalendarFeed(): Promise<{ revoked: boolean }> {
    return requestJson<{ revoked: boolean }>('/api/calendar/feed-settings', {
      method: 'DELETE',
    });
  },

  getPreferences(): Promise<{ preferences: UserPreferences }> {
    return requestJson<{ preferences: UserPreferences }>('/api/users/me/preferences');
  },

  updatePreferences(body: Partial<UserPreferences>): Promise<{ preferences: UserPreferences }> {
    return requestJson<{ preferences: UserPreferences }>('/api/users/me/preferences', {
      method: 'PUT',
      body: JSON.stringify(body),
    });
  },

  getAiBriefing(body: { range: 'TODAY' | 'WEEK'; timezone: string }): Promise<AiBriefingResponse> {
    return requestJson<AiBriefingResponse>('/api/ai/briefing', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  suggestTaskChecklist(body: {
    title: string;
    description?: string;
    existingItems?: string[];
  }): Promise<{ items: string[] }> {
    return requestJson<{ items: string[] }>('/api/ai/suggest-checklist', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },

  extractMeetingActionItems(body: {
    eventId: number;
    notes: string;
    timezone: string;
  }): Promise<AiActionItemsResponse> {
    return requestJson<AiActionItemsResponse>('/api/ai/extract-action-items', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  },
};
