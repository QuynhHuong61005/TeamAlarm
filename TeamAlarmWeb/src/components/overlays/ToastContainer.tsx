import { AnimatePresence, motion } from 'motion/react';
import { X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';

const variantStyles: Record<string, string> = {
  info: 'border-primary/35 border-l-primary text-fg',
  success: 'border-emerald-500/40 border-l-emerald-500 text-emerald-950 dark:text-emerald-100',
  warning: 'border-amber-500/40 border-l-amber-500 text-amber-950 dark:text-amber-100',
  error: 'border-rose-500/40 border-l-rose-500 text-rose-950 dark:text-rose-100',
};

export function ToastContainer() {
  const toasts = useAppStore((s) => s.toasts);
  const dismissToast = useAppStore((s) => s.dismissToast);

  return (
    <div
      aria-live="polite"
      className="pointer-events-none fixed bottom-20 right-4 z-[60] flex w-full max-w-sm flex-col gap-2 px-4 sm:px-0 lg:bottom-5"
    >
      <AnimatePresence initial={false}>
        {toasts.map((t) => (
          <motion.div
            key={t.id}
            layout
            initial={{ opacity: 0, x: 24, scale: 0.96 }}
            animate={{ opacity: 1, x: 0, scale: 1 }}
            exit={{ opacity: 0, x: 24, scale: 0.94 }}
            transition={{ type: 'spring', stiffness: 420, damping: 32 }}
            className={`ta-glass-strong pointer-events-auto flex items-start justify-between gap-2 rounded-2xl border-l-4 px-3.5 py-2.5 text-sm ${variantStyles[t.variant] || variantStyles.info}`}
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
          </motion.div>
        ))}
      </AnimatePresence>
    </div>
  );
}
