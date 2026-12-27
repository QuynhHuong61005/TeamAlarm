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
  if (init.body && !headers.has('Content-Type')) {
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

import type { AiParseEventRequest, AiParseEventResponse, AppConfig, User } from '../types/api';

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

  parseEventWithAi(body: AiParseEventRequest, signal?: AbortSignal): Promise<AiParseEventResponse> {
    return requestJson<AiParseEventResponse>('/api/ai/parse-event', {
      method: 'POST',
      body: JSON.stringify(body),
      signal,
    });
  },
};
