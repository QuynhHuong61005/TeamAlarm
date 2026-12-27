import type { WsConnectionStatus } from '../types/api';

export class WsApiError extends Error {
  readonly code: string;
  readonly details?: Record<string, unknown> | null;

  constructor(errorObj?: { code?: string; message?: string; details?: Record<string, unknown> | null }) {
    super(errorObj?.message || 'Lỗi không xác định từ máy chủ');
    this.name = 'WsApiError';
    this.code = errorObj?.code || 'INTERNAL_ERROR';
    this.details = errorObj?.details || null;
  }
}

export interface WsResponseEnvelope<T = Record<string, unknown>> {
  type: 'RESPONSE';
  requestId: string;
  action: string;
  ok: boolean;
  data: T;
  error?: { code: string; message: string; details?: Record<string, unknown> | null };
  serverTime?: string;
}

type PushHandler = (data: Record<string, unknown>, serverTime?: string) => void;
type StatusListener = (status: WsConnectionStatus) => void;
type ReconnectListener = () => void;

function buildDefaultWsUrl(): string {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${window.location.host}/ws`;
}

export class TeamAlarmWsClient {
  private ws: WebSocket | null = null;
  private seq = 1;
  private pending = new Map<
    string,
    { resolve: (val: WsResponseEnvelope<unknown>) => void; reject: (err: Error) => void; timer: number }
  >();
  private pushHandlers = new Map<string, Set<PushHandler>>();
  private statusListeners = new Set<StatusListener>();
  private reconnectListeners = new Set<ReconnectListener>();
  private status: WsConnectionStatus = 'DISCONNECTED';
  private wsSessionId: string | null = null;

  private manualClose = false;
  private reconnectAttempt = 0;
  private reconnectTimer: number | null = null;
  private heartbeatTimer: number | null = null;
  private connectPromise: Promise<void> | null = null;

  getSessionId(): string | null {
    return this.wsSessionId;
  }

  setSessionId(id: string | null): void {
    this.wsSessionId = id;
  }

  onStatusChange(fn: StatusListener): () => void {
    this.statusListeners.add(fn);
    fn(this.status);
    return () => this.statusListeners.delete(fn);
  }

  onReconnect(fn: ReconnectListener): () => void {
    this.reconnectListeners.add(fn);
    return () => this.reconnectListeners.delete(fn);
  }

  onPush(eventName: string, fn: PushHandler): () => void {
    if (!this.pushHandlers.has(eventName)) {
      this.pushHandlers.set(eventName, new Set());
    }
    this.pushHandlers.get(eventName)!.add(fn);
    return () => this.pushHandlers.get(eventName)?.delete(fn);
  }

  private setStatus(next: WsConnectionStatus): void {
    if (this.status !== next) {
      this.status = next;
      for (const fn of this.statusListeners) {
        fn(next);
      }
    }
  }

  connect(): Promise<void> {
    this.manualClose = false;
    this.clearReconnectTimer();

    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      return Promise.resolve();
    }
    if (this.connectPromise) {
      return this.connectPromise;
    }

    const isReconnect = this.reconnectAttempt > 0;
    this.setStatus(isReconnect ? 'RECONNECTING' : 'CONNECTING');
    const url = buildDefaultWsUrl();

    this.connectPromise = new Promise((resolve, reject) => {
      let settled = false;
      let socket: WebSocket;
      try {
        socket = new WebSocket(url);
      } catch (err) {
        this.connectPromise = null;
        this.setStatus('DISCONNECTED');
        reject(err instanceof Error ? err : new Error('Không thể khởi tạo WebSocket'));
        return;
      }

      this.ws = socket;

      socket.addEventListener('open', () => {
        const wasReconnect = this.reconnectAttempt > 0;
        this.reconnectAttempt = 0;
        this.connectPromise = null;
        this.setStatus('CONNECTED');
        this.startHeartbeat();
        if (!settled) {
          settled = true;
          resolve();
        }
        if (wasReconnect) {
          for (const fn of this.reconnectListeners) {
            fn();
          }
        }
      });

      socket.addEventListener('message', (evt) => {
        this.handleRawMessage(String(evt.data));
      });

      socket.addEventListener('close', (evt) => {
        this.stopHeartbeat();
        this.connectPromise = null;
        this.wsSessionId = null;
        this.rejectAllPending(new Error('Kết nối WebSocket đã bị đóng'));

        if (!settled) {
          settled = true;
          reject(new Error('Không thể kết nối thời gian thực tới máy chủ'));
        }

        // Mã 4001 = FORCE_LOGOUT, 4003 = INVALID_ORIGIN -> không tự reconnect
        if (this.manualClose || evt.code === 4001 || evt.code === 4003) {
          this.setStatus('DISCONNECTED');
        } else {
          this.scheduleReconnect();
        }
      });

      socket.addEventListener('error', () => {
        // 'close' event sẽ chạy ngay sau đó để reject / reconnect
      });
    });

    return this.connectPromise;
  }

  disconnect(): void {
    this.manualClose = true;
    this.clearReconnectTimer();
    this.stopHeartbeat();
    this.connectPromise = null;
    this.wsSessionId = null;
    if (this.ws) {
      try {
        this.ws.close(1000, 'Client disconnect');
      } catch {
        // ignore
      }
      this.ws = null;
    }
    this.rejectAllPending(new Error('Đã ngắt kết nối'));
    this.setStatus('DISCONNECTED');
  }

  private scheduleReconnect(): void {
    const delays = [1000, 2000, 5000];
    const delay = delays[Math.min(this.reconnectAttempt, delays.length - 1)];
    this.reconnectAttempt += 1;
    this.setStatus('RECONNECTING');

    this.clearReconnectTimer();
    this.reconnectTimer = window.setTimeout(() => {
      if (this.manualClose) return;
      this.connect().catch(() => {
        // 'close' sẽ tự lên lịch lần tiếp theo
      });
    }, delay);
  }

  private clearReconnectTimer(): void {
    if (this.reconnectTimer !== null) {
      window.clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  private startHeartbeat(): void {
    this.stopHeartbeat();
    this.heartbeatTimer = window.setInterval(() => {
      if (this.ws && this.ws.readyState === WebSocket.OPEN) {
        this.request('PING', {}, 5000).catch(() => {
          // ignore silent heartbeat failure
        });
      }
    }, 25000);
  }

  private stopHeartbeat(): void {
    if (this.heartbeatTimer !== null) {
      window.clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = null;
    }
  }

  private handleRawMessage(raw: string): void {
    let msg: Record<string, unknown>;
    try {
      msg = JSON.parse(raw) as Record<string, unknown>;
    } catch {
      return;
    }

    if (msg.type === 'PUSH' && typeof msg.event === 'string') {
      const set = this.pushHandlers.get(msg.event);
      if (set) {
        const data = (msg.data as Record<string, unknown>) || {};
        const serverTime = typeof msg.serverTime === 'string' ? msg.serverTime : undefined;
        for (const fn of set) {
          fn(data, serverTime);
        }
      }
      return;
    }

    if (msg.type === 'RESPONSE' && typeof msg.requestId === 'string') {
      const entry = this.pending.get(msg.requestId);
      if (!entry) return;
      window.clearTimeout(entry.timer);
      this.pending.delete(msg.requestId);

      if (msg.ok) {
        const data = msg.data as Record<string, unknown> | undefined;
        if (data && typeof data.wsSessionId === 'string') {
          this.wsSessionId = data.wsSessionId;
        }
        entry.resolve(msg as unknown as WsResponseEnvelope<unknown>);
      } else {
        entry.reject(new WsApiError(msg.error as { code?: string; message?: string; details?: Record<string, unknown> | null }));
      }
    }
  }

  async request<T = Record<string, unknown>>(
    action: string,
    payload: Record<string, unknown> = {},
    timeoutMs = 10000,
  ): Promise<WsResponseEnvelope<T>> {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      await this.connect();
    }

    const requestId = `req-${this.seq++}`;
    return new Promise((resolve, reject) => {
      const timer = window.setTimeout(() => {
        this.pending.delete(requestId);
        reject(new Error(`Hết thời gian chờ phản hồi cho ${action}`));
      }, timeoutMs);

      this.pending.set(requestId, {
        resolve: resolve as (val: WsResponseEnvelope<unknown>) => void,
        reject,
        timer,
      });

      try {
        this.ws!.send(JSON.stringify({ requestId, action, payload }));
      } catch (err) {
        window.clearTimeout(timer);
        this.pending.delete(requestId);
        reject(err instanceof Error ? err : new Error('Không thể gửi yêu cầu'));
      }
    });
  }

  private rejectAllPending(error: Error): void {
    for (const entry of this.pending.values()) {
      window.clearTimeout(entry.timer);
      entry.reject(error);
    }
    this.pending.clear();
  }
}

export const wsClient = new TeamAlarmWsClient();
