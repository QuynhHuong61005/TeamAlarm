import { Link } from 'react-router-dom';
import {
  ArrowRight,
  CalendarClock,
  Moon,
  Move3d,
  ShieldCheck,
  Sparkles,
  Sun,
  Timer,
  Users,
  Video,
  Zap,
} from 'lucide-react';
import { motion } from 'motion/react';
import { useAppStore } from '../store/useAppStore';
import { Spatial3DCanvas } from '../components/three/Spatial3DCanvas';
import { TiltCard } from '../components/motion/MotionPrimitives';

export function LandingPage() {
  const theme = useAppStore((s) => s.theme);
  const toggleTheme = useAppStore((s) => s.toggleTheme);

  const previewEvents = [
    { day: 'T2', title: 'Standup đầu tuần', time: '08:30 – 09:00', color: '#2563EB', top: '12%', h: '20%' },
    { day: 'T3', title: 'Review thiết kế API', time: '10:00 – 11:30', color: '#6366F1', top: '34%', h: '28%' },
    { day: 'T4', title: 'Họp khách hàng Q1', time: '14:00 – 15:30', color: '#10B981', top: '52%', h: '25%' },
    { day: 'T5', title: 'Chốt tiến độ sprint', time: '09:00 – 10:30', color: '#F59E0B', top: '20%', h: '26%' },
    { day: 'T6', title: 'Demo sản phẩm 3D', time: '15:00 – 16:30', color: '#06B6D4', top: '56%', h: '26%' },
  ];

  const features = [
    {
      icon: Sun,
      accent: 'from-amber-500/20 to-orange-500/10 text-amber-600 dark:text-amber-300',
      title: 'Trung tâm "Hôm nay" & Up Next',
      desc: 'Đếm ngược trực tiếp cuộc họp sắp tới ngay trên thanh trên cùng, gom trọn lịch hôm nay, việc đến hạn và poll chờ bạn chọn.',
    },
    {
      icon: Video,
      accent: 'from-blue-500/20 to-indigo-500/10 text-blue-600 dark:text-blue-300',
      title: 'Vào họp 1-click & Báo thức 3D',
      desc: 'Gắn link Google Meet / Zoom / Teams vào lịch & poll; bấm "Vào họp ngay" trên báo thức 3D để mở phòng và tự động báo Sẵn sàng.',
    },
    {
      icon: Timer,
      accent: 'from-emerald-500/20 to-teal-500/10 text-emerald-600 dark:text-emerald-300',
      title: 'Focus Zen 3D theo Lịch & Task',
      desc: 'Biến time-block thành phiên tập trung với vòng quỹ đạo Chrono Orbit 3D toàn màn hình, vẫn đảm bảo báo thức họp thật nổ đúng giờ.',
    },
    {
      icon: ShieldCheck,
      accent: 'from-violet-500/20 to-indigo-500/10 text-violet-600 dark:text-violet-300',
      title: 'Phân quyền 4 cấp & Realtime',
      desc: 'Đồng bộ lịch, lời mời, RSVP và khóa chống ghi đè tức thì qua WebSocket cho Chủ nhóm, Phó nhóm, Biên tập viên và Người xem.',
    },
  ];

  return (
    <div className="min-h-screen overflow-x-clip bg-bg text-fg">
      {/* Glass Sticky Header */}
      <header className="ta-glass-strong sticky top-0 z-30 border-x-0 border-t-0">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between px-4 sm:px-6">
          <Link to="/" className="flex items-center gap-2.5 font-semibold tracking-tight">
            <span className="ta-btn-primary flex h-9 w-9 items-center justify-center rounded-xl">
              <CalendarClock className="h-5 w-5" />
            </span>
            <span className="text-lg font-bold">TeamAlarm</span>
          </Link>

          <div className="flex items-center gap-2 sm:gap-3">
            <button
              type="button"
              onClick={toggleTheme}
              className="flex h-9 w-9 items-center justify-center rounded-xl border border-border bg-surface/70 text-muted transition hover:bg-surface-2 hover:text-fg"
              aria-label="Chuyển giao diện Sáng / Tối"
            >
              {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
            </button>
            <Link
              to="/login"
              className="rounded-xl px-3.5 py-2 text-sm font-medium text-fg transition hover:bg-surface-2"
            >
              Đăng nhập
            </Link>
            <Link
              to="/register"
              className="ta-btn-primary rounded-xl px-4 py-2 text-sm font-semibold"
            >
              Bắt đầu miễn phí
            </Link>
          </div>
        </div>
      </header>

      <main>
        {/* Spatial 2-Column Hero */}
        <section className="ta-mesh-hero relative border-b border-border/60">
          <div className="mx-auto grid max-w-6xl items-center gap-10 px-4 pb-16 pt-12 sm:px-6 sm:pt-16 lg:grid-cols-12 lg:gap-8 lg:pb-20 lg:pt-18">
            <motion.div
              initial={{ opacity: 0, y: 14 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.36, ease: [0.16, 1, 0.3, 1] }}
              className="text-center lg:col-span-6 lg:text-left"
            >
              <div className="ta-glass mb-5 inline-flex items-center gap-2 rounded-full px-3.5 py-1.5 text-xs font-semibold text-fg/85 shadow-xs">
                <span className="h-2 w-2 animate-pulse rounded-full bg-emerald-500" />
                Lịch làm việc &amp; nhắc nhở nhóm thời gian thực
              </div>

              <h1 className="text-4xl font-bold tracking-tight sm:text-5xl lg:text-[56px] lg:leading-[1.08]">
                Cả nhóm luôn đúng giờ,{' '}
                <span className="bg-gradient-to-r from-primary via-accent to-cyan-500 bg-clip-text text-transparent">
                  không bỏ lỡ lịch hẹn nào.
                </span>
              </h1>

              <p className="mx-auto mt-5 max-w-xl text-base leading-relaxed text-muted sm:text-lg lg:mx-0">
                Quản lý lịch cá nhân và lịch nhóm trong một không gian Spatial tinh gọn.
                Kéo-thả đổi giờ mượt mà, đồng bộ WebSocket tức thì, Focus Zen 3D và báo thức chính xác từng giây.
              </p>

              <div className="mt-8 flex flex-col items-center gap-3 sm:flex-row sm:justify-center lg:justify-start">
                <Link
                  to="/register"
                  className="ta-btn-primary inline-flex w-full items-center justify-center gap-2 rounded-xl px-6 py-3 text-sm font-semibold sm:w-auto"
                >
                  Tạo tài khoản miễn phí
                  <ArrowRight className="h-4 w-4" />
                </Link>
                <Link
                  to="/login"
                  className="ta-glass inline-flex w-full items-center justify-center gap-2 rounded-xl px-6 py-3 text-sm font-semibold text-fg transition hover:bg-surface sm:w-auto"
                >
                  Tôi đã có tài khoản
                </Link>
              </div>

              <div className="mt-8 flex flex-wrap items-center justify-center gap-2 text-xs text-muted lg:justify-start">
                <span className="ta-glass inline-flex items-center gap-1.5 rounded-full px-3 py-1">
                  <Zap className="h-3.5 w-3.5 text-primary" /> Realtime WebSocket
                </span>
                <span className="ta-glass inline-flex items-center gap-1.5 rounded-full px-3 py-1">
                  <Sparkles className="h-3.5 w-3.5 text-accent" /> Trợ lý AI Gemini
                </span>
                <span className="ta-glass inline-flex items-center gap-1.5 rounded-full px-3 py-1">
                  <ShieldCheck className="h-3.5 w-3.5 text-emerald-500" /> 100% Tự chủ &amp; CSP-safe
                </span>
              </div>
            </motion.div>

            {/* Interactive 3D Chrono Orbit Showcase */}
            <motion.div
              initial={{ opacity: 0, scale: 0.96 }}
              animate={{ opacity: 1, scale: 1 }}
              transition={{ duration: 0.5, ease: [0.16, 1, 0.3, 1], delay: 0.08 }}
              className="relative flex flex-col items-center lg:col-span-6"
            >
              <div className="relative h-[320px] w-full max-w-[520px] sm:h-[390px] lg:h-[440px]">
                <Spatial3DCanvas variant="hero" theme={theme} className="h-full w-full" />
              </div>
              <div className="ta-glass mt-1 inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-[11px] font-medium text-muted">
                <Move3d className="h-3.5 w-3.5 text-primary" />
                Kéo để xoay 3D · Đồng bộ giờ thực
              </div>
            </motion.div>
          </div>
        </section>

        {/* Interactive 3D Tilt Week Preview */}
        <section className="mx-auto max-w-6xl px-4 py-16 sm:px-6 lg:py-20">
          <div className="mx-auto mb-10 max-w-2xl text-center">
            <h2 className="text-2xl font-bold tracking-tight sm:text-3xl">
              Nhìn toàn cảnh tuần làm việc trong một ánh mắt
            </h2>
            <p className="mt-2.5 text-sm text-muted sm:text-base">
              Lịch làm việc sắc nét, tối ưu cho thao tác kéo-thả &amp; kéo chọn tạo khung giờ trực tiếp.
            </p>
          </div>

          <TiltCard maxTilt={3.5} glowColor="#4f46e5" className="mx-auto max-w-5xl rounded-3xl">
            <div className="ta-card-elevated ta-shadow-lg overflow-hidden rounded-3xl">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border bg-surface-2/70 px-4 py-3">
                <div className="flex items-center gap-2">
                  <span className="h-2.5 w-2.5 rounded-full bg-red-400" />
                  <span className="h-2.5 w-2.5 rounded-full bg-amber-400" />
                  <span className="h-2.5 w-2.5 rounded-full bg-emerald-400" />
                  <span className="ml-3 text-xs font-medium text-muted">Tháng 12, 2026 · Chế độ Tuần</span>
                </div>
                <div className="hidden items-center gap-1.5 rounded-full border border-emerald-500/35 bg-emerald-500/12 px-2.5 py-0.5 text-[11px] font-semibold text-emerald-700 sm:inline-flex dark:text-emerald-300">
                  <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-emerald-500" />
                  <span className="ta-tabular">8:12 nữa</span>
                  <span className="opacity-80">· Standup đầu tuần</span>
                </div>
                <div className="flex items-center gap-2 text-xs text-muted">
                  <span className="inline-flex items-center gap-1 rounded-full bg-primary/10 px-2.5 py-0.5 font-medium text-primary">
                    <Users className="h-3 w-3" /> 4 online
                  </span>
                </div>
              </div>

              <div className="grid grid-cols-5 divide-x divide-border">
                {previewEvents.map((ev) => (
                  <div key={ev.day} className="relative h-64 bg-surface p-2 sm:h-72 sm:p-3">
                    <div className="mb-2 text-center text-xs font-semibold text-muted">{ev.day}</div>
                    <div
                      className="ta-event-soft absolute inset-x-1.5 rounded-xl p-2 shadow-xs transition hover:-translate-y-0.5 sm:inset-x-2"
                      style={{ top: ev.top, height: ev.h, '--ev-color': ev.color } as React.CSSProperties}
                    >
                      <div className="ta-event-accent-text truncate text-[11px] font-semibold sm:text-xs">{ev.title}</div>
                      <div className="ta-tabular mt-0.5 hidden text-[10px] text-muted sm:block">{ev.time}</div>
                    </div>
                  </div>
                ))}
              </div>
            </div>
          </TiltCard>
        </section>

        {/* Bento Features */}
        <section className="border-t border-border/70 bg-surface/60 py-16 lg:py-20">
          <div className="mx-auto max-w-6xl px-4 sm:px-6">
            <div className="mx-auto max-w-2xl text-center">
              <h2 className="text-2xl font-bold tracking-tight sm:text-3xl">
                Thiết kế cho công việc nhóm thực tế
              </h2>
              <p className="mt-3 text-sm text-muted sm:text-base">
                Mọi chi tiết được tối ưu để đội ngũ của bạn phối hợp nhanh, rõ ràng và đáng tin cậy.
              </p>
            </div>

            <div className="mt-10 grid gap-5 sm:grid-cols-2 lg:grid-cols-4">
              {features.map((f, idx) => {
                const Icon = f.icon;
                return (
                  <motion.div
                    key={f.title}
                    initial={{ opacity: 0, y: 16 }}
                    whileInView={{ opacity: 1, y: 0 }}
                    viewport={{ once: true, amount: 0.2 }}
                    transition={{ duration: 0.34, delay: idx * 0.06, ease: [0.16, 1, 0.3, 1] }}
                    className="ta-card-elevated group rounded-2xl p-5 transition duration-200 hover:-translate-y-1 hover:border-primary/40"
                  >
                    <span
                      className={`inline-flex h-11 w-11 items-center justify-center rounded-2xl bg-gradient-to-br ${f.accent}`}
                    >
                      <Icon className="h-5 w-5" />
                    </span>
                    <h3 className="mt-4 text-base font-semibold text-fg">{f.title}</h3>
                    <p className="mt-1.5 text-sm leading-relaxed text-muted">{f.desc}</p>
                  </motion.div>
                );
              })}
            </div>
          </div>
        </section>

        {/* Footer CTA */}
        <section className="ta-mesh-subtle border-t border-border/70 py-16">
          <div className="mx-auto flex max-w-4xl flex-col items-center gap-5 px-4 text-center sm:px-6">
            <h2 className="text-2xl font-bold tracking-tight sm:text-3xl">
              Sẵn sàng tổ chức lịch trình gọn gàng hơn?
            </h2>
            <p className="max-w-lg text-sm text-muted">
              Mở không gian TeamAlarm ngay hôm nay — đồng bộ thời gian thực trên mọi thiết bị.
            </p>
            <Link
              to="/register"
              className="ta-btn-primary inline-flex items-center gap-2 rounded-xl px-6 py-3 text-sm font-semibold"
            >
              Đăng ký ngay
              <ArrowRight className="h-4 w-4" />
            </Link>
          </div>
        </section>
      </main>

      <footer className="border-t border-border bg-surface py-6 text-center text-xs text-muted">
        TeamAlarm © {new Date().getFullYear()} — Hệ thống đặt lịch &amp; nhắc nhở nhóm thời gian thực.
      </footer>
    </div>
  );
}
