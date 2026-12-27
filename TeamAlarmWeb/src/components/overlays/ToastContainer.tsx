import { X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';

const variantStyles: Record<string, string> = {
  info: 'border-primary/30 bg-surface text-fg',
  success: 'border-success/40 bg-emerald-50 text-emerald-900 dark:bg-emerald-950/90 dark:text-emerald-100',
  warning: 'border-warning/40 bg-amber-50 text-amber-900 dark:bg-amber-950/90 dark:text-amber-100',
  error: 'border-danger/40 bg-red-50 text-red-900 dark:bg-red-950/90 dark:text-red-100',
};

export function ToastContainer() {
  const toasts = useAppStore((s) => s.toasts);
  const dismissToast = useAppStore((s) => s.dismissToast);

  if (toasts.length === 0) return null;

  return (
    <div
      aria-live="polite"
      className="pointer-events-none fixed bottom-4 right-4 z-[60] flex w-full max-w-sm flex-col gap-2 px-4 sm:px-0"
    >
      {toasts.map((t) => (
        <div
          key={t.id}
          className={`pointer-events-auto flex items-start justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-sm shadow-lg ${variantStyles[t.variant] || variantStyles.info}`}
        >
          <span className="leading-snug">{t.text}</span>
          <button
            type="button"
            onClick={() => dismissToast(t.id)}
            className="shrink-0 opacity-60 transition hover:opacity-100"
            aria-label="Đóng thông báo"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      ))}
    </div>
  );
}
