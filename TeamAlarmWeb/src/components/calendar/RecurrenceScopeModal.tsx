import { useEffect, useState } from 'react';
import { Repeat, X } from 'lucide-react';
import type { RecurrenceEditScope } from '../../types/api';
import { formatDateTimeVN } from '../../lib/dateUtils';

interface RecurrenceScopeModalProps {
  open: boolean;
  actionLabel: string;
  eventTitle?: string;
  occurrenceStart?: string | null;
  onCancel: () => void;
  onConfirm: (scope: RecurrenceEditScope) => void;
}

const SCOPE_OPTIONS: Array<{
  scope: RecurrenceEditScope;
  title: string;
  description: string;
}> = [
  {
    scope: 'THIS',
    title: 'Chỉ buổi này',
    description: 'Các buổi khác trong chuỗi lặp giữ nguyên không đổi.',
  },
  {
    scope: 'THIS_AND_FOLLOWING',
    title: 'Buổi này và các buổi sau',
    description: 'Tách thành chuỗi mới bắt đầu từ buổi đang chọn.',
  },
  {
    scope: 'ALL',
    title: 'Toàn bộ chuỗi',
    description: 'Áp dụng thay đổi cho mọi buổi trong chuỗi sự kiện lặp.',
  },
];

export function RecurrenceScopeModal({
  open,
  actionLabel,
  eventTitle,
  occurrenceStart,
  onCancel,
  onConfirm,
}: RecurrenceScopeModalProps) {
  const [selected, setSelected] = useState<RecurrenceEditScope>('THIS');

  useEffect(() => {
    if (open) {
      setSelected('THIS');
    }
  }, [open]);

  if (!open) return null;

  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center p-4">
      <div className="fixed inset-0 bg-black/50 backdrop-blur-[1px]" onClick={onCancel} />
      <div
        role="dialog"
        aria-modal="true"
        className="relative z-10 w-full max-w-md overflow-hidden rounded-2xl border border-border bg-surface shadow-2xl"
      >
        <div className="flex items-start justify-between border-b border-border px-5 py-4">
          <div className="flex items-start gap-2.5">
            <span className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
              <Repeat className="h-4 w-4" />
            </span>
            <div>
              <h3 className="text-sm font-semibold text-fg">{actionLabel} sự kiện lặp lại</h3>
              <p className="mt-0.5 text-xs text-muted">
                {eventTitle ? `“${eventTitle}”` : 'Chọn phạm vi áp dụng'}
                {occurrenceStart ? ` • ${formatDateTimeVN(occurrenceStart)}` : ''}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onCancel}
            className="flex h-7 w-7 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-2 p-5">
          {SCOPE_OPTIONS.map((opt) => {
            const active = selected === opt.scope;
            return (
              <label
                key={opt.scope}
                className={`flex cursor-pointer items-start gap-3 rounded-xl border p-3 transition ${
                  active
                    ? 'border-primary bg-primary/5 ring-1 ring-primary/30'
                    : 'border-border bg-bg hover:bg-surface-2/70'
                }`}
              >
                <input
                  type="radio"
                  name="recurrence-scope"
                  value={opt.scope}
                  checked={active}
                  onChange={() => setSelected(opt.scope)}
                  className="mt-0.5 h-4 w-4 accent-primary"
                />
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-fg">{opt.title}</div>
                  <div className="mt-0.5 text-xs text-muted">{opt.description}</div>
                </div>
              </label>
            );
          })}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-border px-5 py-3.5">
          <button
            type="button"
            onClick={onCancel}
            className="rounded-lg border border-border px-3.5 py-2 text-xs font-medium text-fg transition hover:bg-surface-2"
          >
            Hủy bỏ
          </button>
          <button
            type="button"
            onClick={() => onConfirm(selected)}
            className="rounded-lg bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover"
          >
            Xác nhận {actionLabel.toLowerCase()}
          </button>
        </div>
      </div>
    </div>
  );
}
