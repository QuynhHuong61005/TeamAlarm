import { Link, useLocation, useNavigate } from 'react-router-dom';
import { CalendarDays, CheckSquare, Clock, ListChecks, Plus, Settings, Shield, Sparkles, Users, X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { MiniCalendar } from './MiniCalendar';

interface SidebarProps {
  openDesktop: boolean;
  openMobile: boolean;
  onCloseMobile: () => void;
  onCreateEvent: () => void;
  onOpenAiQuick?: () => void;
  onOpenFindFreeTime?: () => void;
}

const ROLE_SHORT_COLORS: Record<string, string> = {
  OWNER: 'bg-amber-500/15 text-amber-700 dark:text-amber-300',
  ADMIN: 'bg-blue-500/15 text-blue-700 dark:text-blue-300',
  EDITOR: 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300',
  VIEWER: 'bg-slate-500/15 text-slate-600 dark:text-slate-300',
};

export function Sidebar({
  openDesktop,
  openMobile,
  onCloseMobile,
  onCreateEvent,
  onOpenAiQuick,
  onOpenFindFreeTime,
}: SidebarProps) {
  const location = useLocation();
  const navigate = useNavigate();

  const user = useAppStore((s) => s.user);
  const appConfig = useAppStore((s) => s.appConfig);
  const anchorDate = useAppStore((s) => s.anchorDate);
  const setAnchorDate = useAppStore((s) => s.setAnchorDate);
  const groups = useAppStore((s) => s.groups);
  const groupOnlineIds = useAppStore((s) => s.groupOnlineIds);
  const showPersonal = useAppStore((s) => s.showPersonal);
  const setShowPersonal = useAppStore((s) => s.setShowPersonal);
  const showTaskDeadlinesOnCalendar = useAppStore((s) => s.showTaskDeadlinesOnCalendar);
  const setShowTaskDeadlinesOnCalendar = useAppStore((s) => s.setShowTaskDeadlinesOnCalendar);
  const includeCancelled = useAppStore((s) => s.includeCancelled);
  const setIncludeCancelled = useAppStore((s) => s.setIncludeCancelled);
  const hiddenGroupIds = useAppStore((s) => s.hiddenGroupIds);
  const toggleGroupVisibility = useAppStore((s) => s.toggleGroupVisibility);
  const showAllSources = useAppStore((s) => s.showAllSources);
  const unvotedOpenPollCount = useAppStore((s) => s.unvotedOpenPollCount);
  const taskBadgeCount = useAppStore((s) => s.taskBadgeCount);

  const groupList = Array.from(groups.values());
  const allShown = showPersonal && hiddenGroupIds.size === 0;

  const content = (
    <div className="flex h-full flex-col gap-5 overflow-y-auto bg-surface p-4">
      <div className="flex items-center justify-between lg:hidden">
        <span className="text-sm font-semibold">TeamAlarm</span>
        <button
          type="button"
          onClick={onCloseMobile}
          className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
          aria-label="Đóng thanh bên"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="space-y-2">
        <button
          type="button"
          onClick={() => {
            onCloseMobile();
            onCreateEvent();
          }}
          className="flex w-full items-center justify-center gap-2 rounded-xl bg-primary px-4 py-2.5 text-sm font-semibold text-white shadow-sm transition hover:bg-primary-hover"
        >
          <Plus className="h-4 w-4" />
          Tạo lịch mới
        </button>

        {appConfig.aiEnabled && onOpenAiQuick && (
          <button
            type="button"
            onClick={() => {
              onCloseMobile();
              onOpenAiQuick();
            }}
            className="flex w-full items-center justify-center gap-2 rounded-xl border border-primary/30 bg-primary/8 px-4 py-2 text-xs font-semibold text-primary transition hover:bg-primary/15"
          >
            <Sparkles className="h-3.5 w-3.5" />
            Tạo nhanh bằng AI
          </button>
        )}

        {groupList.length > 0 && onOpenFindFreeTime && (
          <button
            type="button"
            onClick={() => {
              onCloseMobile();
              onOpenFindFreeTime();
            }}
            className="flex w-full items-center justify-center gap-2 rounded-xl border border-border bg-bg px-4 py-2 text-xs font-semibold text-fg transition hover:border-primary/40 hover:bg-surface-2"
          >
            <Clock className="h-3.5 w-3.5 text-primary" />
            Tìm giờ trống nhóm
          </button>
        )}
      </div>

      {/* Navigation */}
      <nav className="space-y-1">
        <Link
          to="/app/calendar"
          onClick={onCloseMobile}
          className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
            location.pathname.startsWith('/app/calendar')
              ? 'bg-primary/10 text-primary'
              : 'text-fg hover:bg-surface-2'
          }`}
        >
          <CalendarDays className="h-4 w-4" />
          Lịch làm việc
        </Link>
        <Link
          to="/app/tasks"
          onClick={onCloseMobile}
          className={`flex items-center justify-between gap-2 rounded-lg px-3 py-2 text-sm font-medium transition ${
            location.pathname.startsWith('/app/tasks')
              ? 'bg-primary/10 text-primary'
              : 'text-fg hover:bg-surface-2'
          }`}
        >
          <span className="flex items-center gap-2.5">
            <CheckSquare className="h-4 w-4" />
            Công việc
          </span>
          {taskBadgeCount > 0 && (
            <span className="inline-flex min-w-5 items-center justify-center rounded-full bg-rose-500 px-1.5 py-0.5 text-[10px] font-bold text-white">
              {taskBadgeCount}
            </span>
          )}
        </Link>
        <Link
          to="/app/groups"
          onClick={onCloseMobile}
          className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
            location.pathname.startsWith('/app/groups')
              ? 'bg-primary/10 text-primary'
              : 'text-fg hover:bg-surface-2'
          }`}
        >
          <Users className="h-4 w-4" />
          Nhóm của tôi
        </Link>
        <Link
          to="/app/polls"
          onClick={onCloseMobile}
          className={`flex items-center justify-between gap-2 rounded-lg px-3 py-2 text-sm font-medium transition ${
            location.pathname.startsWith('/app/polls')
              ? 'bg-primary/10 text-primary'
              : 'text-fg hover:bg-surface-2'
          }`}
        >
          <span className="flex items-center gap-2.5">
            <ListChecks className="h-4 w-4" />
            Bình chọn giờ
          </span>
          {unvotedOpenPollCount > 0 && (
            <span className="inline-flex min-w-5 items-center justify-center rounded-full bg-rose-500 px-1.5 py-0.5 text-[10px] font-bold text-white">
              {unvotedOpenPollCount}
            </span>
          )}
        </Link>
        <Link
          to="/app/settings"
          onClick={onCloseMobile}
          className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
            location.pathname.startsWith('/app/settings')
              ? 'bg-primary/10 text-primary'
              : 'text-fg hover:bg-surface-2'
          }`}
        >
          <Settings className="h-4 w-4" />
          Cài đặt &amp; Bảo mật
        </Link>
        {user?.systemRole === 'SUPER_ADMIN' && (
          <Link
            to="/app/admin"
            onClick={onCloseMobile}
            className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
              location.pathname.startsWith('/app/admin')
                ? 'bg-primary/10 text-primary'
                : 'text-fg hover:bg-surface-2'
            }`}
          >
            <Shield className="h-4 w-4" />
            Quản trị hệ thống
          </Link>
        )}
      </nav>

      {/* Mini Calendar */}
      <div className="border-t border-border pt-4">
        <MiniCalendar
          selectedDate={anchorDate}
          onSelectDate={(d) => {
            setAnchorDate(d);
            if (!location.pathname.startsWith('/app/calendar')) {
              navigate('/app/calendar');
            }
            onCloseMobile();
          }}
        />
      </div>

      {/* Filters */}
      <div className="border-t border-border pt-4">
        <div className="mb-2 flex items-center justify-between px-1">
          <h3 className="text-[11px] font-semibold uppercase tracking-wider text-muted">Bộ lọc lịch</h3>
          {!allShown && (
            <button
              type="button"
              onClick={showAllSources}
              className="text-[11px] font-medium text-primary hover:underline"
            >
              Hiện tất cả
            </button>
          )}
        </div>
        <div className="space-y-1.5 text-sm">
          <label className="flex cursor-pointer items-center gap-2.5 rounded-lg px-1.5 py-1 hover:bg-surface-2">
            <input
              type="checkbox"
              checked={showPersonal}
              onChange={(e) => setShowPersonal(e.target.checked)}
              className="h-4 w-4 rounded accent-emerald-500"
            />
            <span className="h-2.5 w-2.5 rounded-full bg-emerald-500" />
            <span className="truncate">Lịch cá nhân</span>
          </label>
          <label className="flex cursor-pointer items-center gap-2.5 rounded-lg px-1.5 py-1 hover:bg-surface-2">
            <input
              type="checkbox"
              checked={showTaskDeadlinesOnCalendar}
              onChange={(e) => setShowTaskDeadlinesOnCalendar(e.target.checked)}
              className="h-4 w-4 rounded accent-amber-500"
            />
            <CheckSquare className="h-3.5 w-3.5 text-amber-500" />
            <span className="truncate">Hiện hạn công việc</span>
          </label>
          <label className="flex cursor-pointer items-center gap-2.5 rounded-lg px-1.5 py-1 text-muted hover:bg-surface-2">
            <input
              type="checkbox"
              checked={includeCancelled}
              onChange={(e) => setIncludeCancelled(e.target.checked)}
              className="h-4 w-4 rounded accent-slate-500"
            />
            <span className="truncate">Hiện lịch đã hủy</span>
          </label>
        </div>
      </div>

      {/* Groups List */}
      <div className="border-t border-border pt-4">
        <div className="mb-2 flex items-center justify-between px-1">
          <h3 className="text-[11px] font-semibold uppercase tracking-wider text-muted">Nhóm</h3>
          <Link
            to="/app/groups"
            onClick={onCloseMobile}
            className="text-[11px] font-medium text-primary hover:underline"
          >
            + Tạo / Quản lý
          </Link>
        </div>
        {groupList.length === 0 ? (
          <p className="px-1 text-xs text-muted">Chưa tham gia nhóm nào</p>
        ) : (
          <div className="space-y-1">
            {groupList.map((g) => {
              const id = Number(g.id);
              const checked = !hiddenGroupIds.has(id);
              const onlineCount = groupOnlineIds.get(id)?.size ?? 0;
              return (
                <div
                  key={id}
                  className="group flex items-center gap-2 rounded-lg px-1.5 py-1.5 transition hover:bg-surface-2"
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => toggleGroupVisibility(id)}
                    className="h-4 w-4 shrink-0 rounded accent-primary"
                    title="Hiện/ẩn lịch nhóm"
                  />
                  <Link
                    to={`/app/groups/${id}`}
                    onClick={onCloseMobile}
                    className="min-w-0 flex-1"
                  >
                    <div className="truncate text-sm font-medium text-fg">{g.name}</div>
                    <div className="mt-0.5 flex items-center gap-1.5 text-[11px] text-muted">
                      <span
                        className={`rounded px-1.5 py-0.2 text-[10px] font-semibold ${ROLE_SHORT_COLORS[g.currentUserRole] || ROLE_SHORT_COLORS.VIEWER}`}
                      >
                        {g.currentUserRole}
                      </span>
                      <span className="inline-flex items-center gap-1">
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${
                            onlineCount > 0 ? 'bg-success' : 'bg-muted/40'
                          }`}
                        />
                        {onlineCount > 0 ? `${onlineCount} online` : `${g.memberCount || 1} TV`}
                      </span>
                    </div>
                  </Link>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );

  return (
    <>
      {/* Desktop collapsible sidebar */}
      <aside
        className={`hidden shrink-0 border-r border-border transition-all duration-200 lg:block ${
          openDesktop ? 'w-64' : 'w-0 overflow-hidden border-r-0'
        }`}
      >
        <div className="h-full w-64">{content}</div>
      </aside>

      {/* Mobile slide-over drawer */}
      {openMobile && (
        <div className="fixed inset-0 z-50 flex lg:hidden">
          <div className="fixed inset-0 bg-black/35 backdrop-blur-[1px]" onClick={onCloseMobile} />
          <aside className="relative z-10 h-full w-72 max-w-[85vw] border-r border-border shadow-2xl">
            {content}
          </aside>
        </div>
      )}
    </>
  );
}
