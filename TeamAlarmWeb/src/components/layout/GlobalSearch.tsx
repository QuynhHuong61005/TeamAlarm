import { useEffect, useRef, useState } from 'react';
import { CalendarDays, Loader2, MapPin, Search, X } from 'lucide-react';
import { wsClient } from '../../lib/wsClient';
import { formatDateTimeVN } from '../../lib/dateUtils';
import type { CalendarEvent } from '../../types/api';

interface GlobalSearchProps {
  onSelectEvent: (event: CalendarEvent) => void;
}

export function GlobalSearch({ onSelectEvent }: GlobalSearchProps) {
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<CalendarEvent[]>([]);
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, []);

  useEffect(() => {
    const trimmed = query.trim();
    if (!trimmed) {
      setResults([]);
      setLoading(false);
      return;
    }

    const timer = window.setTimeout(async () => {
      setLoading(true);
      try {
        const resp = await wsClient.request<{ events: CalendarEvent[] }>('EVENT_SEARCH', {
          keyword: trimmed,
          includeCancelled: true,
          limit: 12,
        });
        setResults(resp.data.events || []);
      } catch {
        setResults([]);
      } finally {
        setLoading(false);
      }
    }, 250);

    return () => window.clearTimeout(timer);
  }, [query]);

  return (
    <div ref={wrapRef} className="relative min-w-[130px] flex-1 max-w-[210px] 2xl:max-w-[280px]">
      <div className="relative flex items-center">
        <Search className="pointer-events-none absolute left-2.5 h-4 w-4 text-muted" />
        <input
          type="text"
          value={query}
          onFocus={() => setOpen(true)}
          onChange={(e) => {
            setQuery(e.target.value);
            setOpen(true);
          }}
          placeholder="Tìm lịch hẹn..."
          aria-label="Tìm kiếm sự kiện toàn cục"
          className="h-9 w-full rounded-lg border border-border bg-bg pl-8 pr-7 text-sm outline-none transition placeholder:text-muted/70 focus:border-primary focus:ring-2 focus:ring-primary/20"
        />
        {query && (
          <button
            type="button"
            onClick={() => {
              setQuery('');
              setResults([]);
            }}
            className="absolute right-2 text-muted hover:text-fg"
            aria-label="Xóa tìm kiếm"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        )}
      </div>

      {open && query.trim().length > 0 && (
        <div className="absolute left-0 right-0 top-11 z-50 max-h-80 min-w-[260px] overflow-y-auto rounded-xl border border-border bg-surface p-1.5 shadow-xl shadow-slate-900/10 dark:shadow-black/40">
          {loading ? (
            <div className="flex items-center justify-center gap-2 py-6 text-xs text-muted">
              <Loader2 className="h-4 w-4 animate-spin" />
              Đang tìm kiếm...
            </div>
          ) : results.length === 0 ? (
            <div className="py-6 text-center text-xs text-muted">
              Không tìm thấy lịch hẹn phù hợp
            </div>
          ) : (
            <div className="space-y-0.5">
              {results.map((ev) => (
                <button
                  key={ev.id}
                  type="button"
                  onClick={() => {
                    setOpen(false);
                    onSelectEvent(ev);
                  }}
                  className="flex w-full items-start gap-2.5 rounded-lg px-2.5 py-2 text-left transition hover:bg-surface-2"
                >
                  <span
                    className="mt-1.5 h-2.5 w-2.5 shrink-0 rounded-full"
                    style={{ backgroundColor: ev.color || '#2563EB' }}
                  />
                  <div className="min-w-0 flex-1">
                    <div
                      className={`truncate text-sm font-medium ${
                        ev.status === 'CANCELLED' ? 'text-muted line-through' : 'text-fg'
                      }`}
                    >
                      {ev.title}
                    </div>
                    <div className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11px] text-muted">
                      <span className="inline-flex items-center gap-1">
                        <CalendarDays className="h-3 w-3" />
                        {formatDateTimeVN(ev.startTime)}
                      </span>
                      {ev.groupName && (
                        <span className="rounded bg-surface-2 px-1.5 py-0.2 text-[10px] font-medium">
                          {ev.groupName}
                        </span>
                      )}
                      {ev.location && (
                        <span className="inline-flex items-center gap-0.5 truncate">
                          <MapPin className="h-3 w-3" />
                          {ev.location}
                        </span>
                      )}
                    </div>
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
