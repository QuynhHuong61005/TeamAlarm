import type { CalendarEvent, RecurrenceConfig, RecurrenceFrequency } from '../types/api';
import { formatDateVN, pad2, toIsoWithLocalOffset } from './dateUtils';

export const DAY_TOKENS = ['MO', 'TU', 'WE', 'TH', 'FR', 'SA', 'SU'] as const;

export const DAY_TOKEN_LABELS: Record<string, string> = {
  MO: 'T2',
  TU: 'T3',
  WE: 'T4',
  TH: 'T5',
  FR: 'T6',
  SA: 'T7',
  SU: 'CN',
};

const JS_DAY_TO_TOKEN = ['SU', 'MO', 'TU', 'WE', 'TH', 'FR', 'SA'];

export function getEventKey(ev: Pick<CalendarEvent, 'id' | 'occurrenceKey'>): string {
  return ev.occurrenceKey || String(ev.id);
}

export function getDayTokenFromDate(dateInput: Date | string): string {
  const d = dateInput instanceof Date ? dateInput : new Date(dateInput);
  if (Number.isNaN(d.getTime())) return 'MO';
  return JS_DAY_TO_TOKEN[d.getDay()] || 'MO';
}

export function defaultRecurrenceConfig(fallbackStartLocal?: string): RecurrenceConfig {
  const token = fallbackStartLocal ? getDayTokenFromDate(fallbackStartLocal) : 'MO';
  const defaultUntilDate = (() => {
    const base = fallbackStartLocal ? new Date(fallbackStartLocal) : new Date();
    const d = Number.isNaN(base.getTime()) ? new Date() : new Date(base.getTime());
    d.setMonth(d.getMonth() + 1);
    return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
  })();
  return {
    freq: 'NONE',
    interval: 1,
    byDays: [token],
    endMode: 'NEVER',
    count: 10,
    untilDate: defaultUntilDate,
  };
}

export function parseRruleToConfig(
  rrule?: string | null,
  fallbackStartLocal?: string,
): RecurrenceConfig {
  const base = defaultRecurrenceConfig(fallbackStartLocal);
  if (!rrule || !rrule.trim()) return base;

  const cleaned = rrule.trim().replace(/^RRULE:/i, '');
  let freq: RecurrenceConfig['freq'] = 'NONE';
  let interval = 1;
  let byDays: string[] = [];
  let endMode: RecurrenceConfig['endMode'] = 'NEVER';
  let count = base.count;
  let untilDate = base.untilDate;

  for (const part of cleaned.split(';')) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const eq = trimmed.indexOf('=');
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim().toUpperCase();
    const val = trimmed.slice(eq + 1).trim();
    if (key === 'FREQ') {
      const up = val.toUpperCase();
      if (up === 'DAILY' || up === 'WEEKLY' || up === 'MONTHLY' || up === 'YEARLY') {
        freq = up as RecurrenceFrequency;
      }
    } else if (key === 'INTERVAL') {
      const n = Number(val);
      if (Number.isInteger(n) && n >= 1 && n <= 365) {
        interval = n;
      }
    } else if (key === 'BYDAY') {
      const tokens = val
        .split(',')
        .map((t) => t.trim().toUpperCase())
        .filter((t) => (DAY_TOKENS as readonly string[]).includes(t));
      byDays = DAY_TOKENS.filter((d) => tokens.includes(d));
    } else if (key === 'COUNT') {
      const n = Number(val);
      if (Number.isInteger(n) && n >= 1 && n <= 500) {
        endMode = 'COUNT';
        count = n;
      }
    } else if (key === 'UNTIL') {
      const parsed = new Date(val);
      if (!Number.isNaN(parsed.getTime())) {
        endMode = 'UNTIL';
        untilDate = `${parsed.getFullYear()}-${pad2(parsed.getMonth() + 1)}-${pad2(parsed.getDate())}`;
      }
    }
  }

  if (freq === 'WEEKLY' && byDays.length === 0) {
    byDays = base.byDays;
  }

  return { freq, interval, byDays, endMode, count, untilDate };
}

export function buildRruleFromConfig(cfg: RecurrenceConfig): string | null {
  if (cfg.freq === 'NONE') return null;

  const parts: string[] = [`FREQ=${cfg.freq}`];
  const safeInterval = Math.max(1, Math.min(365, Math.round(cfg.interval || 1)));
  if (safeInterval > 1) {
    parts.push(`INTERVAL=${safeInterval}`);
  }
  if (cfg.freq === 'WEEKLY' && cfg.byDays.length > 0) {
    const ordered = DAY_TOKENS.filter((d) => cfg.byDays.includes(d));
    if (ordered.length > 0) {
      parts.push(`BYDAY=${ordered.join(',')}`);
    }
  }
  if (cfg.endMode === 'COUNT') {
    const safeCount = Math.max(1, Math.min(500, Math.round(cfg.count || 1)));
    parts.push(`COUNT=${safeCount}`);
  } else if (cfg.endMode === 'UNTIL' && cfg.untilDate) {
    const [y, m, d] = cfg.untilDate.split('-').map(Number);
    if (y && m && d) {
      const endOfDay = new Date(y, m - 1, d, 23, 59, 59);
      parts.push(`UNTIL=${toIsoWithLocalOffset(endOfDay)}`);
    }
  }
  return parts.join(';');
}

export function formatRecurrenceSummaryVN(rrule?: string | null): string {
  if (!rrule || !rrule.trim()) return 'Không lặp lại';
  const cfg = parseRruleToConfig(rrule);
  if (cfg.freq === 'NONE') return 'Không lặp lại';

  const unitLabel =
    cfg.freq === 'DAILY'
      ? 'ngày'
      : cfg.freq === 'WEEKLY'
        ? 'tuần'
        : cfg.freq === 'MONTHLY'
          ? 'tháng'
          : 'năm';

  let text = cfg.interval > 1 ? `Mỗi ${cfg.interval} ${unitLabel}` : `Hàng ${unitLabel}`;
  if (cfg.freq === 'WEEKLY' && cfg.byDays.length > 0) {
    const days = cfg.byDays.map((d) => DAY_TOKEN_LABELS[d] || d).join(', ');
    text += ` (${days})`;
  }
  if (cfg.endMode === 'COUNT') {
    text += ` • ${cfg.count} lần`;
  } else if (cfg.endMode === 'UNTIL' && cfg.untilDate) {
    const [y, m, d] = cfg.untilDate.split('-').map(Number);
    if (y && m && d) {
      text += ` • đến ${formatDateVN(new Date(y, m - 1, d))}`;
    }
  }
  return text;
}
