import { useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { isSameDay, startOfWeekMonday, addDays } from '../../lib/dateUtils';

interface MiniCalendarProps {
  selectedDate: Date;
  onSelectDate: (d: Date) => void;
}

export function MiniCalendar({ selectedDate, onSelectDate }: MiniCalendarProps) {
  const [cursor, setCursor] = useState(
    () => new Date(selectedDate.getFullYear(), selectedDate.getMonth(), 1),
  );

  const today = new Date();
  const gridStart = startOfWeekMonday(cursor);
  const days = Array.from({ length: 42 }, (_, i) => addDays(gridStart, i));
  const monthLabel = `Tháng ${cursor.getMonth() + 1}, ${cursor.getFullYear()}`;

  return (
    <div className="select-none">
      <div className="mb-2 flex items-center justify-between px-1">
        <span className="text-xs font-semibold text-fg">{monthLabel}</span>
        <div className="flex items-center gap-0.5">
          <button
            type="button"
            onClick={() => setCursor(new Date(cursor.getFullYear(), cursor.getMonth() - 1, 1))}
            className="flex h-6 w-6 items-center justify-center rounded-md text-muted transition hover:bg-surface-2 hover:text-fg"
            aria-label="Tháng trước"
          >
            <ChevronLeft className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            onClick={() => setCursor(new Date(cursor.getFullYear(), cursor.getMonth() + 1, 1))}
            className="flex h-6 w-6 items-center justify-center rounded-md text-muted transition hover:bg-surface-2 hover:text-fg"
            aria-label="Tháng sau"
          >
            <ChevronRight className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      <div className="grid grid-cols-7 text-center text-[10px] font-medium text-muted">
        {['T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'CN'].map((label) => (
          <div key={label} className="py-1">
            {label}
          </div>
        ))}
      </div>

      <div className="grid grid-cols-7 gap-y-0.5 text-center">
        {days.map((d) => {
          const inMonth = d.getMonth() === cursor.getMonth();
          const isToday = isSameDay(d, today);
          const isSelected = isSameDay(d, selectedDate);
          return (
            <button
              key={d.toISOString()}
              type="button"
              onClick={() => onSelectDate(d)}
              className={`mx-auto flex h-7 w-7 items-center justify-center rounded-full text-xs transition ${
                isSelected
                  ? 'bg-primary font-semibold text-white'
                  : isToday
                    ? 'bg-primary/15 font-semibold text-primary'
                    : inMonth
                      ? 'text-fg hover:bg-surface-2'
                      : 'text-muted/50 hover:bg-surface-2'
              }`}
            >
              {d.getDate()}
            </button>
          );
        })}
      </div>
    </div>
  );
}
