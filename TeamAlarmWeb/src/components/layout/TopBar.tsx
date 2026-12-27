import { useEffect, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { motion } from 'motion/react';
import {
  Bell,
  CalendarClock,
  ChevronLeft,
  ChevronRight,
  Download,
  LogOut,
  Mail,
  Menu,
  Moon,
  MoonStar,
  Settings,
  Sparkles,
  Sun,
  WifiOff,
} from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { startOfWeekMonday, addDays } from '../../lib/dateUtils';
import { UserAvatar } from '../common/UserAvatar';
import { isInQuietHours } from '../../lib/userPreferences';
import type { CalendarEvent, CalendarViewMode } from '../../types/api';
import { GlobalSearch } from './GlobalSearch';
import { UpNextPill } from './UpNextPill';

interface TopBarProps {
  onToggleSidebar: () => void;
  onOpenNotifications: () => void;
  onOpenInvitations: () => void;
  onOpenAiQuick?: () => void;
  onOpenBriefing: () => void;
  onOpenIcs: () => void;
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onSelectSearchEvent: (ev: CalendarEvent) => void;
  onLogout: () => Promise<void>;
}

const VIEW_OPTIONS: Array<{ mode: CalendarViewMode; label: string }> = [
  { mode: 'day', label: 'Ngày' },
  { mode: 'week', label: 'Tuần' },
  { mode: 'month', label: 'Tháng' },
  { mode: 'agenda', label: 'Sắp tới' },
];

function getCalendarTitle(viewMode: CalendarViewMode, anchor: Date): string {
  if (viewMode === 'day') {
    return `${anchor.getDate()} Tháng ${anchor.getMonth() + 1}, ${anchor.getFullYear()}`;
  }
  if (viewMode === 'week') {
    const start = startOfWeekMonday(anchor);
    const end = addDays(start, 6);
    if (start.getMonth() === end.getMonth()) {
      return `Tháng ${start.getMonth() + 1}, ${start.getFullYear()}`;
    }
    return `T${start.getMonth() + 1} – T${end.getMonth() + 1}, ${end.getFullYear()}`;
  }
  return `Tháng ${anchor.getMonth() + 1}, ${anchor.getFullYear()}`;
}

export function TopBar({
  onToggleSidebar,
  onOpenNotifications,
  onOpenInvitations,
  onOpenAiQuick,
  onOpenBriefing,
  onOpenIcs,
  onOpenEvent,
  onSelectSearchEvent,
  onLogout,
}: TopBarProps) {
  const location = useLocation();
  const isCalendarPage = location.pathname.startsWith('/app/calendar');

  const user = useAppStore((s) => s.user);
  const appConfig = useAppStore((s) => s.appConfig);
  const wsStatus = useAppStore((s) => s.wsStatus);
  const theme = useAppStore((s) => s.theme);
  const toggleTheme = useAppStore((s) => s.toggleTheme);
  const viewMode = useAppStore((s) => s.viewMode);
  const setViewMode = useAppStore((s) => s.setViewMode);
  const anchorDate = useAppStore((s) => s.anchorDate);
  const setAnchorDate = useAppStore((s) => s.setAnchorDate);
  const invitationsCount = useAppStore((s) => s.invitations.length);
  const unreadCount = useAppStore((s) => s.unreadCount);
  const preferences = useAppStore((s) => s.preferences);
  const inDnd = isInQuietHours(preferences);

  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, []);

  const shiftDate = (delta: number) => {
    const next = new Date(anchorDate.getTime());
    if (viewMode === 'day') next.setDate(next.getDate() + delta);
    else if (viewMode === 'week') next.setDate(next.getDate() + delta * 7);
    else next.setMonth(next.getMonth() + delta);
    setAnchorDate(next);
  };

  return (
    <header className="ta-glass-strong sticky top-0 z-30 border-x-0 border-t-0">
      {wsStatus !== 'CONNECTED' && wsStatus !== 'CONNECTING' && (
        <div className="flex items-center justify-center gap-2 bg-amber-500/15 px-3 py-1 text-xs font-medium text-amber-800 dark:text-amber-300">
          <WifiOff className="h-3.5 w-3.5" />
          {wsStatus === 'RECONNECTING'
            ? 'Đang kết nối lại thời gian thực...'
            : 'Mất kết nối thời gian thực — thay đổi có thể bị chậm.'}
        </div>
      )}

      <div className="flex h-14 items-center justify-between gap-2 px-3 sm:px-4">
        {/* Left */}
        <div className="flex shrink-0 items-center gap-2 sm:gap-3">
          <button
            type="button"
            onClick={onToggleSidebar}
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng/mở thanh bên"
          >
            <Menu className="h-5 w-5" />
          </button>

          <Link to="/app/today" className="hidden items-center gap-2 font-semibold sm:flex">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-primary text-white shadow-xs">
              <CalendarClock className="h-4 w-4" />
            </span>
            <span className={`hidden text-[15px] tracking-tight ${isCalendarPage ? '2xl:inline' : 'xl:inline'}`}>
              TeamAlarm
            </span>
          </Link>

          {isCalendarPage && (
            <>
              <div className="hidden shrink-0 items-center gap-1 sm:flex">
                <button
                  type="button"
                  onClick={() => shiftDate(-1)}
                  className="flex h-8 w-8 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                  aria-label="Khoảng trước"
                >
                  <ChevronLeft className="h-4 w-4" />
                </button>
                <button
                  type="button"
                  onClick={() => setAnchorDate(new Date())}
                  className="whitespace-nowrap rounded-lg border border-border px-2.5 py-1 text-xs font-medium transition hover:bg-surface-2"
                >
                  Hôm nay
                </button>
                <button
                  type="button"
                  onClick={() => shiftDate(1)}
                  className="flex h-8 w-8 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                  aria-label="Khoảng sau"
                >
                  <ChevronRight className="h-4 w-4" />
                </button>
              </div>
              <h1 className="hidden whitespace-nowrap text-sm font-semibold sm:block sm:text-base">
                {getCalendarTitle(viewMode, anchorDate)}
              </h1>
            </>
          )}
        </div>

        {/* Center: Up Next pill + Search */}
        <div className="hidden min-w-0 flex-1 items-center justify-center gap-2 px-2 md:flex">
          <UpNextPill onOpenEvent={onOpenEvent} />
          <GlobalSearch onSelectEvent={onSelectSearchEvent} />
        </div>

        {/* Right */}
        <div className="flex shrink-0 items-center gap-1 sm:gap-1.5">
          {isCalendarPage && (
            <>
              <div className="hidden items-center rounded-xl border border-border bg-bg/80 p-0.5 sm:flex">
                {VIEW_OPTIONS.map((opt) => {
                  const active = viewMode === opt.mode;
                  return (
                    <button
                      key={opt.mode}
                      type="button"
                      onClick={() => setViewMode(opt.mode)}
                      className={`relative rounded-lg px-2.5 py-1 text-xs font-medium transition ${
                        active ? 'text-fg' : 'text-muted hover:text-fg'
                      }`}
                    >
                      {active && (
                        <motion.span
                          layoutId="calendar-view-pill"
                          transition={{ type: 'spring', stiffness: 420, damping: 32 }}
                          className="absolute inset-0 rounded-lg bg-surface shadow-xs"
                        />
                      )}
                      <span className="relative z-10">{opt.label}</span>
                    </button>
                  );
                })}
              </div>
              <button
                type="button"
                onClick={onOpenBriefing}
                className="hidden h-8 w-8 items-center justify-center rounded-lg border border-border text-primary transition hover:bg-primary/10 lg:flex"
                title="Tóm tắt lịch AI"
                aria-label="Tóm tắt lịch AI"
              >
                <Sparkles className="h-3.5 w-3.5" />
              </button>
              <button
                type="button"
                onClick={onOpenIcs}
                className="hidden h-8 w-8 items-center justify-center rounded-lg border border-border text-muted transition hover:bg-surface-2 hover:text-fg lg:flex"
                title="Xuất / Nhập .ics"
                aria-label="Xuất / Nhập .ics"
              >
                <Download className="h-3.5 w-3.5" />
              </button>
            </>
          )}

          {inDnd && (
            <Link
              to="/app/settings"
              className="hidden items-center gap-1 rounded-full border border-violet-500/35 bg-violet-500/12 px-2 py-1 text-[11px] font-semibold text-violet-700 transition hover:bg-violet-500/20 sm:inline-flex dark:text-violet-300"
              title="Đang trong khung giờ Không làm phiền (DND) — nhấn để cài đặt"
            >
              <MoonStar className="h-3.5 w-3.5" />
              DND
            </Link>
          )}

          {appConfig.aiEnabled && onOpenAiQuick && (
            <button
              type="button"
              onClick={onOpenAiQuick}
              className="flex h-9 w-9 items-center justify-center rounded-lg text-primary transition hover:bg-primary/10"
              title="Tạo lịch bằng AI (Ctrl+J)"
              aria-label="Tạo lịch bằng AI"
            >
              <Sparkles className="h-4 w-4" />
            </button>
          )}

          <button
            type="button"
            onClick={onOpenInvitations}
            className="relative flex h-9 w-9 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
            title="Lời mời tham gia nhóm"
            aria-label="Lời mời tham gia nhóm"
          >
            <Mail className="h-4 w-4" />
            {invitationsCount > 0 && (
              <span className="absolute right-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-danger px-1 text-[10px] font-bold text-white">
                {invitationsCount}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={onOpenNotifications}
            className="relative flex h-9 w-9 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
            title="Thông báo"
            aria-label="Thông báo"
          >
            <Bell className="h-4 w-4" />
            {unreadCount > 0 && (
              <span className="absolute right-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-primary px-1 text-[10px] font-bold text-white">
                {unreadCount > 99 ? '99+' : unreadCount}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={toggleTheme}
            className="flex h-9 w-9 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
            title="Chuyển chế độ Sáng / Tối"
            aria-label="Chuyển chế độ Sáng / Tối"
          >
            {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
          </button>

          <div ref={menuRef} className="relative">
            <button
              type="button"
              onClick={() => setMenuOpen((o) => !o)}
              className="flex items-center gap-2 rounded-full border border-border bg-bg p-0.5 pr-2 transition hover:bg-surface-2"
              aria-label="Menu tài khoản"
            >
              <UserAvatar
                userId={user?.id}
                avatarUrl={user?.avatarUrl}
                name={user?.fullName || user?.username}
                size="md"
              />
              <span className={`hidden max-w-24 truncate text-xs font-medium ${isCalendarPage ? '2xl:inline' : 'lg:inline'}`}>
                {user?.fullName || user?.username}
              </span>
            </button>

            {menuOpen && (
              <div className="ta-glass-strong animate-popover-in absolute right-0 top-11 z-50 w-56 rounded-2xl p-1.5">
                <div className="border-b border-border px-2.5 py-2">
                  <div className="truncate text-sm font-semibold">{user?.fullName}</div>
                  <div className="truncate text-xs text-muted">@{user?.username}</div>
                </div>
                <Link
                  to="/app/settings"
                  onClick={() => setMenuOpen(false)}
                  className="mt-1 flex items-center gap-2 rounded-lg px-2.5 py-2 text-sm text-fg transition hover:bg-surface-2"
                >
                  <Settings className="h-4 w-4 text-muted" />
                  Cài đặt &amp; Bảo mật
                </Link>
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onLogout();
                  }}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-sm text-danger transition hover:bg-danger/10"
                >
                  <LogOut className="h-4 w-4" />
                  Đăng xuất
                </button>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Mobile date nav & view switcher */}
      {isCalendarPage && (
        <div className="space-y-1.5 border-t border-border/70 px-3 py-1.5 sm:hidden">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={() => shiftDate(-1)}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                aria-label="Khoảng trước"
              >
                <ChevronLeft className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={() => setAnchorDate(new Date())}
                className="rounded-lg border border-border px-2 py-0.5 text-[11px] font-medium transition hover:bg-surface-2"
              >
                Hôm nay
              </button>
              <button
                type="button"
                onClick={() => shiftDate(1)}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg"
                aria-label="Khoảng sau"
              >
                <ChevronRight className="h-4 w-4" />
              </button>
            </div>
            <h1 className="truncate text-xs font-semibold text-fg">
              {getCalendarTitle(viewMode, anchorDate)}
            </h1>
          </div>
          <div className="flex flex-1 items-center rounded-lg border border-border bg-bg p-0.5">
            {VIEW_OPTIONS.map((opt) => (
              <button
                key={opt.mode}
                type="button"
                onClick={() => setViewMode(opt.mode)}
                className={`flex-1 rounded-md py-1 text-[11px] font-medium transition ${
                  viewMode === opt.mode ? 'bg-surface text-fg shadow-xs' : 'text-muted'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>
      )}
    </header>
  );
}
