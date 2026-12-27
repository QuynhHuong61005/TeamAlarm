import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { CalendarClock, Moon, ShieldCheck, Sun, Timer, Zap } from 'lucide-react';
import { motion } from 'motion/react';
import { useAppStore } from '../../store/useAppStore';
import { Spatial3DCanvas } from '../three/Spatial3DCanvas';

interface AuthSpatialLayoutProps {
  children: ReactNode;
  headline?: string;
  subline?: string;
}

const HIGHLIGHTS = [
  { icon: Zap, text: 'Đồng bộ lịch, công việc & báo thức thời gian thực' },
  { icon: Timer, text: 'Focus Zen 3D & vào họp 1-click không bỏ lỡ giờ' },
  { icon: ShieldCheck, text: 'Bảo mật HttpOnly, phân quyền 4 cấp chuẩn nhóm' },
];

export function AuthSpatialLayout({
  children,
  headline = 'Không gian thời gian chính xác cho cả đội ngũ.',
  subline = 'Quản lý lịch cá nhân, lịch nhóm, bình chọn giờ và báo thức đồng bộ tức thì qua WebSocket.',
}: AuthSpatialLayoutProps) {
  const theme = useAppStore((s) => s.theme);
  const toggleTheme = useAppStore((s) => s.toggleTheme);

  return (
    <div className="ta-mesh-subtle relative min-h-screen overflow-hidden text-fg lg:grid lg:grid-cols-12">
      <button
        type="button"
        onClick={toggleTheme}
        className="ta-glass fixed right-4 top-4 z-30 flex h-9 w-9 items-center justify-center rounded-xl text-muted transition hover:text-fg"
        aria-label="Chuyển giao diện Sáng / Tối"
      >
        {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
      </button>

      {/* Left Spatial 3D Showcase (Desktop) */}
      <aside className="ta-mesh-hero relative hidden flex-col justify-between border-r border-border/70 p-10 lg:col-span-6 lg:flex xl:col-span-5">
        <Link to="/" className="relative z-10 inline-flex items-center gap-2.5 self-start font-semibold">
          <span className="ta-btn-primary flex h-10 w-10 items-center justify-center rounded-xl">
            <CalendarClock className="h-5 w-5" />
          </span>
          <span className="text-xl font-bold tracking-tight">TeamAlarm</span>
        </Link>

        <div className="relative my-4 flex h-[320px] items-center justify-center xl:h-[360px]">
          <Spatial3DCanvas variant="auth" theme={theme} className="h-full w-full" />
        </div>

        <div className="relative z-10 space-y-5">
          <div>
            <h2 className="text-2xl font-bold tracking-tight text-fg xl:text-[28px] xl:leading-tight">
              {headline}
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-muted">{subline}</p>
          </div>
          <ul className="space-y-2.5">
            {HIGHLIGHTS.map(({ icon: Icon, text }) => (
              <li key={text} className="flex items-center gap-2.5 text-xs font-medium text-fg/85">
                <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-primary/25 bg-primary/10 text-primary">
                  <Icon className="h-3.5 w-3.5" />
                </span>
                <span>{text}</span>
              </li>
            ))}
          </ul>
        </div>
      </aside>

      {/* Right Glass Form Surface */}
      <main className="relative flex min-h-screen flex-col items-center justify-center px-4 py-12 sm:px-6 lg:col-span-6 xl:col-span-7">
        <motion.div
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.28, ease: [0.16, 1, 0.3, 1] }}
          className="ta-glass-strong w-full max-w-md rounded-3xl p-7 sm:p-8"
        >
          <Link to="/" className="mb-6 flex items-center justify-center gap-2.5 lg:hidden">
            <span className="ta-btn-primary flex h-10 w-10 items-center justify-center rounded-xl">
              <CalendarClock className="h-5 w-5" />
            </span>
            <span className="text-xl font-bold tracking-tight">TeamAlarm</span>
          </Link>
          {children}
        </motion.div>
      </main>
    </div>
  );
}
