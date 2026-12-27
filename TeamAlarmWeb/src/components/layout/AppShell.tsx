import { type ReactNode, useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useAppStore } from '../../store/useAppStore';
import { TopBar } from './TopBar';
import { Sidebar } from './Sidebar';
import { MobileBottomNav } from './MobileBottomNav';
import { UpNextMobileStrip } from './UpNextPill';
import { FocusMiniBar } from '../focus/FocusMiniBar';
import { FocusZenModal } from '../focus/FocusZenModal';
import { NotificationsDrawer } from '../overlays/NotificationsDrawer';
import { InvitationsModal } from '../overlays/InvitationsModal';
import { AlarmModal } from '../calendar/AlarmModal';
import { CalendarIcsModal } from '../calendar/CalendarIcsModal';
import { AiBriefingModal } from '../calendar/AiBriefingModal';
import type { CalendarEvent } from '../../types/api';

interface AppShellProps {
  children: ReactNode;
  onCreateEvent: (start?: Date, end?: Date) => void;
  onOpenAiQuick: () => void;
  onOpenFindFreeTime?: () => void;
  onOpenEvent: (
    eventId: number,
    occurrenceStart?: string,
    clickedEvent?: CalendarEvent,
    anchorRect?: DOMRect,
  ) => void;
  onOpenTask: (taskId: number) => void;
  onRefreshWorkspace: () => Promise<void>;
  onLogout: () => Promise<void>;
}

export function AppShell({
  children,
  onCreateEvent,
  onOpenAiQuick,
  onOpenFindFreeTime,
  onOpenEvent,
  onOpenTask,
  onRefreshWorkspace,
  onLogout,
}: AppShellProps) {
  const navigate = useNavigate();
  const location = useLocation();
  const setAnchorDate = useAppStore((s) => s.setAnchorDate);
  const aiEnabled = useAppStore((s) => Boolean(s.appConfig.aiEnabled));

  const [sidebarDesktopOpen, setSidebarDesktopOpen] = useState(true);
  const [sidebarMobileOpen, setSidebarMobileOpen] = useState(false);
  const [notifOpen, setNotifOpen] = useState(false);
  const [invOpen, setInvOpen] = useState(false);
  const [icsOpen, setIcsOpen] = useState(false);
  const [briefingOpen, setBriefingOpen] = useState(false);

  useEffect(() => {
    if (!aiEnabled) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'j') {
        const active = document.activeElement as HTMLElement | null;
        const tag = active?.tagName?.toUpperCase();
        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || active?.isContentEditable) {
          return;
        }
        e.preventDefault();
        onOpenAiQuick();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [aiEnabled, onOpenAiQuick]);

  const handleToggleSidebar = () => {
    if (window.innerWidth >= 1024) {
      setSidebarDesktopOpen((v) => !v);
    } else {
      setSidebarMobileOpen((v) => !v);
    }
  };

  const handleSelectSearchEvent = (ev: CalendarEvent) => {
    setAnchorDate(new Date(ev.startTime));
    navigate('/app/calendar');
    onOpenEvent(ev.id, ev.recurrenceInstanceStart || ev.startTime, ev);
  };

  return (
    <div className="flex h-screen flex-col overflow-hidden bg-bg text-fg">
      <TopBar
        onToggleSidebar={handleToggleSidebar}
        onOpenNotifications={() => setNotifOpen(true)}
        onOpenInvitations={() => setInvOpen(true)}
        onOpenAiQuick={onOpenAiQuick}
        onOpenBriefing={() => setBriefingOpen(true)}
        onOpenIcs={() => setIcsOpen(true)}
        onOpenEvent={onOpenEvent}
        onSelectSearchEvent={handleSelectSearchEvent}
        onLogout={onLogout}
      />

      <UpNextMobileStrip
        onOpenEvent={onOpenEvent}
        hiddenOnPage={location.pathname.startsWith('/app/today')}
      />

      <div className="flex min-h-0 flex-1 overflow-hidden">
        <Sidebar
          openDesktop={sidebarDesktopOpen}
          openMobile={sidebarMobileOpen}
          onCloseMobile={() => setSidebarMobileOpen(false)}
          onCreateEvent={() => onCreateEvent()}
          onOpenAiQuick={onOpenAiQuick}
          onOpenFindFreeTime={onOpenFindFreeTime}
        />

        <main className="relative flex min-w-0 flex-1 flex-col overflow-hidden pb-15 lg:pb-0">
          {children}
        </main>
      </div>

      <MobileBottomNav
        onOpenFindFreeTime={onOpenFindFreeTime}
        onOpenBriefing={() => setBriefingOpen(true)}
        onOpenIcs={() => setIcsOpen(true)}
      />

      <FocusMiniBar />
      <FocusZenModal />

      <NotificationsDrawer
        open={notifOpen}
        onClose={() => setNotifOpen(false)}
        onOpenEvent={(eid) => onOpenEvent(eid)}
        onOpenTask={onOpenTask}
      />

      <InvitationsModal
        open={invOpen}
        onClose={() => setInvOpen(false)}
        onChanged={onRefreshWorkspace}
      />

      <CalendarIcsModal
        open={icsOpen}
        onClose={() => setIcsOpen(false)}
        onImported={onRefreshWorkspace}
      />

      <AiBriefingModal
        open={briefingOpen}
        onClose={() => setBriefingOpen(false)}
        onOpenEvent={(eid, occ) => onOpenEvent(eid, occ)}
        onOpenTask={onOpenTask}
      />

      <AlarmModal onViewEvent={(eid, occ) => onOpenEvent(eid, occ)} onViewTask={onOpenTask} />
    </div>
  );
}
