import { Bell, CheckCheck, X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { formatDateTimeVN } from '../../lib/dateUtils';
import type { NotificationItem } from '../../types/api';

interface NotificationsDrawerProps {
  open: boolean;
  onClose: () => void;
  onOpenEvent: (eventId: number) => void;
  onOpenTask?: (taskId: number) => void;
}

export function NotificationsDrawer({ open, onClose, onOpenEvent, onOpenTask }: NotificationsDrawerProps) {
  const notifications = useAppStore((s) => s.notifications);
  const unreadCount = useAppStore((s) => s.unreadCount);
  const markNotificationReadLocal = useAppStore((s) => s.markNotificationReadLocal);
  const markAllNotificationsReadLocal = useAppStore((s) => s.markAllNotificationsReadLocal);
  const pushToast = useAppStore((s) => s.pushToast);

  if (!open) return null;

  const handleMarkAll = async () => {
    try {
      await wsClient.request('NOTIFICATION_MARK_ALL_READ', {});
      markAllNotificationsReadLocal();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể đánh dấu đã đọc', 'error');
    }
  };

  const handleClickItem = async (n: NotificationItem) => {
    if (!n.read) {
      try {
        const resp = await wsClient.request<{ unreadCount: number }>('NOTIFICATION_MARK_READ', {
          notificationId: n.id,
        });
        markNotificationReadLocal(n.id, Number(resp.data.unreadCount ?? Math.max(0, unreadCount - 1)));
      } catch {
        // ignore
      }
    }
    if (n.taskId && onOpenTask) {
      onClose();
      onOpenTask(Number(n.taskId));
    } else if (n.eventId) {
      onClose();
      onOpenEvent(Number(n.eventId));
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex justify-end">
      <div className="fixed inset-0 bg-black/25 backdrop-blur-[1px]" onClick={onClose} />
      <aside
        role="dialog"
        aria-label="Thông báo"
        className="ta-glass-strong animate-drawer-in relative z-10 flex h-full w-full max-w-sm flex-col border-y-0 border-r-0"
      >
        <div className="flex items-center justify-between border-b border-border px-4 py-3.5">
          <div className="flex items-center gap-2">
            <Bell className="h-4 w-4 text-primary" />
            <h2 className="text-sm font-semibold">Thông báo</h2>
            {unreadCount > 0 && (
              <span className="rounded-full bg-primary/15 px-2 py-0.5 text-[11px] font-semibold text-primary">
                {unreadCount}
              </span>
            )}
          </div>
          <div className="flex items-center gap-1">
            {unreadCount > 0 && (
              <button
                type="button"
                onClick={handleMarkAll}
                className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-xs font-medium text-primary transition hover:bg-primary/10"
              >
                <CheckCheck className="h-3.5 w-3.5" />
                Đọc tất cả
              </button>
            )}
            <button
              type="button"
              onClick={onClose}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
              aria-label="Đóng thông báo"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        <div className="flex-1 overflow-y-auto p-2">
          {notifications.length === 0 ? (
            <div className="flex flex-col items-center justify-center py-16 text-center text-sm text-muted">
              <Bell className="mb-3 h-8 w-8 opacity-30" />
              Chưa có thông báo nào
            </div>
          ) : (
            <div className="space-y-1">
              {notifications.map((n) => (
                <button
                  key={n.id}
                  type="button"
                  onClick={() => handleClickItem(n)}
                  className={`flex w-full items-start gap-2.5 rounded-xl px-3 py-2.5 text-left transition ${
                    n.read ? 'hover:bg-surface-2' : 'bg-primary/5 hover:bg-primary/10'
                  }`}
                >
                  <span
                    className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${
                      n.read ? 'bg-transparent' : 'bg-primary'
                    }`}
                  />
                  <div className="min-w-0 flex-1">
                    <div className="text-sm font-medium text-fg">{n.title}</div>
                    <p className="mt-0.5 text-xs leading-relaxed text-muted">{n.message}</p>
                    <div className="mt-1 text-[11px] text-muted/80">
                      {formatDateTimeVN(n.createdAt)}
                    </div>
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>
      </aside>
    </div>
  );
}
