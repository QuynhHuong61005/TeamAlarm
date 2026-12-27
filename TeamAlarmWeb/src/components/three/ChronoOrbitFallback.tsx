import { useEffect, useState } from 'react';

export interface ChronoOrbitFallbackProps {
  variant: 'hero' | 'auth' | 'focus' | 'alarm';
  theme: 'light' | 'dark';
  progress?: number;
  status?: 'IDLE' | 'RUNNING' | 'PAUSED' | 'COMPLETED';
  isBreak?: boolean;
  urgent?: boolean;
  className?: string;
}

export function ChronoOrbitFallback({
  variant,
  theme,
  progress = 0,
  status = 'IDLE',
  isBreak = false,
  urgent = false,
  className = '',
}: ChronoOrbitFallbackProps) {
  const isDark = theme === 'dark';
  const [now, setNow] = useState(() => new Date());

  useEffect(() => {
    if (variant !== 'hero' && variant !== 'auth') return;
    const t = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(t);
  }, [variant]);

  if (variant === 'focus') {
    const clamped = Math.max(0, Math.min(1, progress));
    const r = 68;
    const c = 2 * Math.PI * r;
    const dashOffset = c * (1 - (status === 'IDLE' ? 0.25 : clamped));
    const accent = isBreak || status === 'COMPLETED' ? '#10b981' : isDark ? '#60a5fa' : '#2563eb';
    const accent2 = isBreak || status === 'COMPLETED' ? '#34d399' : '#6366f1';

    return (
      <div className={`relative flex items-center justify-center ${className}`}>
        <svg viewBox="0 0 180 180" className="h-full w-full max-h-[360px] max-w-[360px]" aria-hidden="true">
          <defs>
            <linearGradient id="ta-focus-grad" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" stopColor={accent} />
              <stop offset="100%" stopColor={accent2} />
            </linearGradient>
            <radialGradient id="ta-focus-core" cx="42%" cy="38%" r="60%">
              <stop offset="0%" stopColor={accent2} stopOpacity={isDark ? '0.45' : '0.26'} />
              <stop offset="100%" stopColor={accent} stopOpacity="0.04" />
            </radialGradient>
          </defs>
          <circle cx="90" cy="90" r="80" fill="none" stroke={isDark ? 'rgba(148,163,184,0.18)' : 'rgba(15,23,42,0.08)'} strokeWidth="1" strokeDasharray="3 6" />
          <circle cx="90" cy="90" r={r} fill="url(#ta-focus-core)" stroke={isDark ? 'rgba(148,163,184,0.18)' : 'rgba(15,23,42,0.1)'} strokeWidth="8" />
          <circle
            cx="90"
            cy="90"
            r={r}
            fill="none"
            stroke="url(#ta-focus-grad)"
            strokeWidth="8"
            strokeLinecap="round"
            strokeDasharray={c}
            strokeDashoffset={dashOffset}
            transform="rotate(-90 90 90)"
            style={{ transition: 'stroke-dashoffset 0.5s ease' }}
          />
          <circle cx="90" cy="90" r="34" fill={isDark ? 'rgba(15,23,42,0.55)' : 'rgba(255,255,255,0.72)'} stroke={accent} strokeOpacity="0.35" strokeWidth="1.5" />
          <circle cx="90" cy="22" r="4.5" fill={accent2} />
        </svg>
      </div>
    );
  }

  if (variant === 'alarm') {
    const primary = urgent ? '#f43f5e' : isDark ? '#3b82f6' : '#2563eb';
    const secondary = urgent ? '#fb7185' : '#f59e0b';

    return (
      <div className={`relative flex items-center justify-center ${className}`}>
        <div
          aria-hidden="true"
          className="animate-pulse-ring absolute h-24 w-24 rounded-full border-2"
          style={{ borderColor: `${primary}66` }}
        />
        <div
          aria-hidden="true"
          className="animate-pulse-ring absolute h-28 w-28 rounded-full border"
          style={{ borderColor: `${secondary}55`, animationDelay: '0.6s' }}
        />
        <svg viewBox="0 0 140 120" className="relative h-full w-full max-h-36 max-w-52" aria-hidden="true">
          <defs>
            <linearGradient id="ta-alarm-grad" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" stopColor={primary} />
              <stop offset="100%" stopColor={secondary} />
            </linearGradient>
          </defs>
          <ellipse cx="70" cy="60" rx="54" ry="18" fill="none" stroke={primary} strokeOpacity="0.35" strokeWidth="1.5" transform="rotate(-14 70 60)" />
          <ellipse cx="70" cy="60" rx="48" ry="16" fill="none" stroke={secondary} strokeOpacity="0.35" strokeWidth="1.5" transform="rotate(18 70 60)" />
          <g className="animate-bell" style={{ transformOrigin: '70px 26px' }}>
            <circle cx="70" cy="24" r="5" fill={secondary} />
            <path d="M46 74 C46 46, 56 30, 70 30 C84 30, 94 46, 94 74 L100 82 L40 82 Z" fill="url(#ta-alarm-grad)" opacity="0.95" />
            <circle cx="70" cy="88" r="7" fill={isDark ? '#f8fafc' : '#0f172a'} />
          </g>
        </svg>
      </div>
    );
  }

  // Hero / Auth Chrono Orbit fallback
  const sec = now.getSeconds();
  const min = now.getMinutes() + sec / 60;
  const hr = (now.getHours() % 12) + min / 60;
  const hrDeg = hr * 30;
  const minDeg = min * 6;
  const secDeg = sec * 6;

  return (
    <div className={`relative flex items-center justify-center ${className}`}>
      <div
        aria-hidden="true"
        className="pointer-events-none absolute h-64 w-64 rounded-full blur-3xl sm:h-80 sm:w-80"
        style={{
          background: isDark
            ? 'radial-gradient(circle, rgba(59,130,246,0.34), rgba(99,102,241,0.2) 55%, transparent 72%)'
            : 'radial-gradient(circle, rgba(37,99,235,0.22), rgba(79,70,229,0.12) 55%, transparent 72%)',
        }}
      />
      <svg viewBox="0 0 360 360" className="relative h-full w-full max-h-[420px] max-w-[420px]" aria-hidden="true">
        <defs>
          <linearGradient id="ta-orbit-ring" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stopColor={isDark ? '#60a5fa' : '#2563eb'} />
            <stop offset="50%" stopColor={isDark ? '#818cf8' : '#4f46e5'} />
            <stop offset="100%" stopColor="#06b6d4" />
          </linearGradient>
          <radialGradient id="ta-dial-glass" cx="38%" cy="32%" r="68%">
            <stop offset="0%" stopColor={isDark ? '#1e293b' : '#ffffff'} stopOpacity="0.9" />
            <stop offset="100%" stopColor={isDark ? '#0f172a' : '#e2e8f0'} stopOpacity="0.45" />
          </radialGradient>
        </defs>

        {/* Elliptical orbital tracks */}
        <g className="animate-spin-slow" style={{ transformOrigin: '180px 180px' }}>
          <ellipse cx="180" cy="180" rx="158" ry="66" fill="none" stroke="url(#ta-orbit-ring)" strokeOpacity="0.45" strokeWidth="1.5" transform="rotate(-22 180 180)" />
          <circle cx="326" cy="122" r="7" fill="#10b981" />
          <circle cx="36" cy="240" r="6" fill="#f59e0b" />
        </g>

        <ellipse cx="180" cy="180" rx="142" ry="52" fill="none" stroke={isDark ? 'rgba(148,163,184,0.35)' : 'rgba(37,99,235,0.28)'} strokeWidth="1.2" transform="rotate(28 180 180)" />
        <circle cx="302" cy="244" r="6.5" fill="#06b6d4" />
        <circle cx="62" cy="116" r="7.5" fill="#6366f1" />

        {/* Main glass chrono ring */}
        <circle cx="180" cy="180" r="96" fill="url(#ta-dial-glass)" stroke="url(#ta-orbit-ring)" strokeWidth="8" />
        <circle cx="180" cy="180" r="82" fill="none" stroke={isDark ? 'rgba(255,255,255,0.12)' : 'rgba(15,23,42,0.08)'} strokeWidth="1" />

        {/* 12 hour markers */}
        {Array.from({ length: 12 }, (_, i) => {
          const angle = (i * 30 * Math.PI) / 180;
          const x1 = 180 + Math.sin(angle) * 68;
          const y1 = 180 - Math.cos(angle) * 68;
          const x2 = 180 + Math.sin(angle) * 76;
          const y2 = 180 - Math.cos(angle) * 76;
          return (
            <line
              key={i}
              x1={x1}
              y1={y1}
              x2={x2}
              y2={y2}
              stroke={isDark ? 'rgba(226,232,240,0.75)' : 'rgba(15,23,42,0.55)'}
              strokeWidth={i % 3 === 0 ? '3' : '1.6'}
              strokeLinecap="round"
            />
          );
        })}

        {/* Live hands */}
        <line x1="180" y1="180" x2="180" y2="136" stroke={isDark ? '#f8fafc' : '#0f172a'} strokeWidth="5" strokeLinecap="round" transform={`rotate(${hrDeg} 180 180)`} />
        <line x1="180" y1="180" x2="180" y2="120" stroke={isDark ? '#93c5fd' : '#2563eb'} strokeWidth="3.5" strokeLinecap="round" transform={`rotate(${minDeg} 180 180)`} />
        <line x1="180" y1="194" x2="180" y2="112" stroke="#f59e0b" strokeWidth="1.8" strokeLinecap="round" transform={`rotate(${secDeg} 180 180)`} />
        <circle cx="180" cy="180" r="6" fill="url(#ta-orbit-ring)" />
      </svg>
    </div>
  );
}
