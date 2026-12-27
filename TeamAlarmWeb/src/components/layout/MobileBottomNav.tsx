import { useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import {
  CalendarDays,
  CheckSquare,
  Clock,
  Download,
  ListChecks,
  MoreHorizontal,
  Settings,
  Shield,
  Sparkles,
  Sun,
  Users,
  X,
} from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';

interface MobileBottomNavProps {
  onOpenFindFreeTime?: () => void;
  onOpenBriefing: () => void;
  onOpenIcs: () => void;
}

export function MobileBottomNav({
  onOpenFindFreeTime,
  onOpenBriefing,
  onOpenIcs,
}: MobileBottomNavProps) {
  const location = useLocation();
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const taskBadgeCount = useAppStore((s) => s.taskBadgeCount);
  const unvotedOpenPollCount = useAppStore((s) => s.unvotedOpenPollCount);
  const [moreOpen, setMoreOpen] = useState(false);

  const isToday = location.pathname.startsWith('/app/today');
  const isCalendar = location.pathname.startsWith('/app/calendar');
  const isTasks = location.pathname.startsWith('/app/tasks');
  const isGroups = location.pathname.startsWith('/app/groups');
  const isMoreActive =
    location.pathname.startsWith('/app/polls') ||
    location.pathname.startsWith('/app/settings') ||
    location.pathname.startsWith('/app/admin');

  const navItemClass = (active: boolean) =>
    `relative flex flex-1 flex-col items-center justify-center gap-0.5 py-2 text-[10px] font-medium transition ${
      active ? 'text-primary' : 'text-muted'
    }`;

  return (
    <>
      <nav
        aria-label="Điều hướng chính trên di động"
        className="ta-glass-strong fixed inset-x-0 bottom-0 z-40 flex h-15 items-stretch border-x-0 border-b-0 lg:hidden"
        style={{ paddingBottom: 'env(safe-area-inset-bottom)' }}
      >
        <Link to="/app/today" className={navItemClass(isToday)}>
          <Sun className="h-5 w-5" />
          <span>Hôm nay</span>
        </Link>
        <Link to="/app/calendar" className={navItemClass(isCalendar)}>
          <CalendarDays className="h-5 w-5" />
          <span>Lịch</span>
        </Link>
        <Link to="/app/tasks" className={navItemClass(isTasks)}>
          <span className="relative">
            <CheckSquare className="h-5 w-5" />
            {taskBadgeCount > 0 && (
              <span className="ta-tabular absolute -right-2 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-500 px-1 text-[9px] font-bold text-white">
                {taskBadgeCount > 9 ? '9+' : taskBadgeCount}
              </span>
            )}
          </span>
          <span>Việc</span>
        </Link>
        <Link to="/app/groups" className={navItemClass(isGroups)}>
          <Users className="h-5 w-5" />
          <span>Nhóm</span>
        </Link>
        <button
          type="button"
          onClick={() => setMoreOpen(true)}
          className={navItemClass(isMoreActive || moreOpen)}
        >
          <span className="relative">
            <MoreHorizontal className="h-5 w-5" />
            {unvotedOpenPollCount > 0 && (
              <span className="absolute -right-1.5 -top-0.5 h-2 w-2 rounded-full bg-rose-500" />
            )}
          </span>
          <span>Thêm</span>
        </button>
      </nav>

      {moreOpen && (
        <div className="fixed inset-0 z-50 flex items-end lg:hidden">
          <div
            className="fixed inset-0 bg-black/45 backdrop-blur-[1px]"
            onClick={() => setMoreOpen(false)}
          />
          <div
            className="animate-sheet-in relative z-10 w-full rounded-t-2xl border-t border-border bg-surface px-4 pb-6 pt-3 shadow-2xl"
            style={{ paddingBottom: 'max(1.5rem, env(safe-area-inset-bottom))' }}
          >
            <div className="mb-3 flex items-center justify-between">
              <span className="text-sm font-semibold text-fg">Tiện ích &amp; Điều hướng</span>
              <button
                type="button"
                onClick={() => setMoreOpen(false)}
                className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
                aria-label="Đóng menu"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <Link
                to="/app/polls"
                onClick={() => setMoreOpen(false)}
                className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg p-3 text-sm font-medium text-fg"
              >
                <span className="flex items-center gap-2">
                  <ListChecks className="h-4 w-4 text-primary" />
                  Bình chọn
                </span>
                {unvotedOpenPollCount > 0 && (
                  <span className="ta-tabular rounded-full bg-rose-500 px-1.5 py-0.5 text-[10px] font-bold text-white">
                    {unvotedOpenPollCount}
                  </span>
                )}
              </Link>

              <button
                type="button"
                onClick={() => {
                  setMoreOpen(false);
                  onOpenBriefing();
                }}
                className="flex items-center gap-2 rounded-xl border border-border bg-bg p-3 text-left text-sm font-medium text-fg"
              >
                <Sparkles className="h-4 w-4 text-primary" />
                Tóm tắt lịch
              </button>

              {groups.size > 0 && onOpenFindFreeTime && (
                <button
                  type="button"
                  onClick={() => {
                    setMoreOpen(false);
                    onOpenFindFreeTime();
                  }}
                  className="flex items-center gap-2 rounded-xl border border-border bg-bg p-3 text-left text-sm font-medium text-fg"
                >
                  <Clock className="h-4 w-4 text-primary" />
                  Giờ trống nhóm
                </button>
              )}

              <button
                type="button"
                onClick={() => {
                  setMoreOpen(false);
                  onOpenIcs();
                }}
                className="flex items-center gap-2 rounded-xl border border-border bg-bg p-3 text-left text-sm font-medium text-fg"
              >
                <Download className="h-4 w-4 text-muted" />
                Xuất/Nhập .ics
              </button>

              <Link
                to="/app/settings"
                onClick={() => setMoreOpen(false)}
                className="flex items-center gap-2 rounded-xl border border-border bg-bg p-3 text-sm font-medium text-fg"
              >
                <Settings className="h-4 w-4 text-muted" />
                Cài đặt
              </Link>

              {user?.systemRole === 'SUPER_ADMIN' && (
                <Link
                  to="/app/admin"
                  onClick={() => setMoreOpen(false)}
                  className="flex items-center gap-2 rounded-xl border border-border bg-bg p-3 text-sm font-medium text-fg"
                >
                  <Shield className="h-4 w-4 text-muted" />
                  Quản trị
                </Link>
              )}
            </div>
          </div>
        </div>
      )}
    </>
  );
}
