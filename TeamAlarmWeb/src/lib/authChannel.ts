const CHANNEL_NAME = 'teamalarm-auth';

type LogoutCallback = (reason?: string) => void;

function getChannel(): BroadcastChannel | null {
  if (typeof window === 'undefined' || typeof BroadcastChannel === 'undefined') {
    return null;
  }
  return new BroadcastChannel(CHANNEL_NAME);
}

export function broadcastLogout(reason?: string): void {
  const ch = getChannel();
  if (!ch) return;
  ch.postMessage({ type: 'LOGOUT', reason: reason || null, at: Date.now() });
  ch.close();
}

export function subscribeLogout(cb: LogoutCallback): () => void {
  const ch = getChannel();
  if (!ch) return () => {};
  const handler = (evt: MessageEvent) => {
    if (evt.data && evt.data.type === 'LOGOUT') {
      cb(typeof evt.data.reason === 'string' ? evt.data.reason : undefined);
    }
  };
  ch.addEventListener('message', handler);
  return () => {
    ch.removeEventListener('message', handler);
    ch.close();
  };
}
