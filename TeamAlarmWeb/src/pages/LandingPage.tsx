import { Link } from 'react-router-dom';
import {
  ArrowRight,
  BellRing,
  CalendarClock,
  GitMerge,
  Moon,
  ShieldCheck,
  Sun,
  Users,
  Zap,
} from 'lucide-react';
import { useAppStore } from '../store/useAppStore';

export function LandingPage() {
  const theme = useAppStore((s) => s.theme);
  const toggleTheme = useAppStore((s) => s.toggleTheme);

  const previewEvents = [
    { day: 'T2', title: 'Standup đầu tuần', time: '08:30 – 09:00', color: '#2563EB', top: '12%', h: '18%' },
    { day: 'T3', title: 'Review thiết kế API', time: '10:00 – 11:30', color: '#7C3AED', top: '34%', h: '28%' },
    { day: 'T4', title: 'Họp khách hàng Q1', time: '14:00 – 15:30', color: '#10B981', top: '54%', h: '24%' },
    { day: 'T5', title: 'Chốt tiến độ sprint', time: '09:00 – 10:30', color: '#F59E0B', top: '20%', h: '26%' },
    { day: 'T6', title: 'Demo sản phẩm nội bộ', time: '15:00 – 16:30', color: '#06B6D4', top: '58%', h: '26%' },
  ];

  const features = [
    {
      icon: Zap,
      title: 'Đồng bộ thời gian thực',
      desc: 'Mọi thay đổi lịch, lời mời và phản hồi RSVP cập nhật ngay lập tức trên mọi thiết bị qua WebSocket.',
    },
    {
      icon: ShieldCheck,
      title: 'Phân quyền nhóm 4 cấp',
      desc: 'Kiểm soát chặt chẽ vai trò Chủ nhóm, Phó nhóm, Biên tập viên và Người xem cho từng không gian làm việc.',
    },
    {
      icon: BellRing,
      title: 'Nhắc nhở chuẩn giờ',
      desc: 'Nhiều mốc nhắc linh hoạt trước giờ họp, chuông cảnh báo trực quan và hỗ trợ thông báo trình duyệt.',
    },
    {
      icon: GitMerge,
      title: 'Chống xung đột khi sửa chung',
      desc: 'Cơ chế khóa phiên bản thông minh ngăn ghi đè nhầm khi nhiều thành viên cùng kéo-thả hoặc chỉnh sửa.',
    },
  ];

  return (
    <div className="min-h-screen bg-bg text-fg">
      {/* Header */}
      <header className="sticky top-0 z-30 border-b border-border/80 bg-surface/85 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between px-4 sm:px-6">
          <Link to="/" className="flex items-center gap-2.5 font-semibold tracking-tight">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-primary text-white shadow-sm">
              <CalendarClock className="h-5 w-5" />
            </span>
            <span className="text-lg">TeamAlarm</span>
          </Link>

          <div className="flex items-center gap-2 sm:gap-3">
            <button
              type="button"
              onClick={toggleTheme}
              className="flex h-9 w-9 items-center justify-center rounded-lg border border-border text-muted transition hover:bg-surface-2 hover:text-fg"
              aria-label="Chuyển giao diện Sáng / Tối"
            >
              {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
            </button>
            <Link
              to="/login"
              className="rounded-lg px-3.5 py-2 text-sm font-medium text-fg transition hover:bg-surface-2"
            >
              Đăng nhập
            </Link>
            <Link
              to="/register"
              className="rounded-lg bg-primary px-4 py-2 text-sm font-medium text-white shadow-sm transition hover:bg-primary-hover"
            >
              Bắt đầu miễn phí
            </Link>
          </div>
        </div>
      </header>

      {/* Hero */}
      <main>
        <section className="mx-auto max-w-6xl px-4 pb-16 pt-14 sm:px-6 sm:pt-20">
          <div className="mx-auto max-w-3xl text-center">
            <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-border bg-surface px-3.5 py-1 text-xs font-medium text-muted shadow-xs">
              <span className="h-2 w-2 rounded-full bg-success" />
              Lịch làm việc &amp; nhắc nhở nhóm thế hệ mới
            </div>
            <h1 className="text-4xl font-bold tracking-tight sm:text-5xl lg:text-6xl">
              Cả nhóm luôn đúng giờ,{' '}
              <span className="text-primary">không bỏ lỡ lịch hẹn nào.</span>
            </h1>
            <p className="mx-auto mt-5 max-w-2xl text-base leading-relaxed text-muted sm:text-lg">
              Quản lý lịch cá nhân và lịch nhóm trong một không gian tối giản kiểu Google Calendar.
              Kéo-thả đổi giờ mượt mà, đồng bộ tức thì, phân quyền rõ ràng và báo thức chính xác.
            </p>
            <div className="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row">
              <Link
                to="/register"
                className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-primary px-6 py-3 text-sm font-semibold text-white shadow-sm transition hover:bg-primary-hover sm:w-auto"
              >
                Tạo tài khoản miễn phí
                <ArrowRight className="h-4 w-4" />
              </Link>
              <Link
                to="/login"
                className="inline-flex w-full items-center justify-center gap-2 rounded-xl border border-border bg-surface px-6 py-3 text-sm font-semibold text-fg transition hover:bg-surface-2 sm:w-auto"
              >
                Tôi đã có tài khoản
              </Link>
            </div>
          </div>

          {/* Interactive-style Preview Card */}
          <div className="mx-auto mt-14 max-w-5xl overflow-hidden rounded-2xl border border-border bg-surface shadow-xl shadow-slate-900/5 dark:shadow-black/30">
            <div className="flex items-center justify-between border-b border-border bg-surface-2/60 px-4 py-3">
              <div className="flex items-center gap-2">
                <span className="h-2.5 w-2.5 rounded-full bg-red-400" />
                <span className="h-2.5 w-2.5 rounded-full bg-amber-400" />
                <span className="h-2.5 w-2.5 rounded-full bg-emerald-400" />
                <span className="ml-3 text-xs font-medium text-muted">Tháng 12, 2026 • Chế độ Tuần</span>
              </div>
              <div className="flex items-center gap-2 text-xs text-muted">
                <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/10 px-2.5 py-0.5 font-medium text-emerald-600 dark:text-emerald-400">
                  <Users className="h-3 w-3" /> 4 thành viên online
                </span>
              </div>
            </div>

            <div className="grid grid-cols-5 divide-x divide-border">
              {previewEvents.map((ev) => (
                <div key={ev.day} className="relative h-64 bg-surface p-2 sm:h-72 sm:p-3">
                  <div className="mb-2 text-center text-xs font-semibold text-muted">{ev.day}</div>
                  <div
                    className="absolute inset-x-1.5 rounded-lg p-2 text-white shadow-sm sm:inset-x-2"
                    style={{ top: ev.top, height: ev.h, backgroundColor: ev.color }}
                  >
                    <div className="truncate text-[11px] font-semibold sm:text-xs">{ev.title}</div>
                    <div className="mt-0.5 hidden text-[10px] opacity-90 sm:block">{ev.time}</div>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </section>

        {/* Features */}
        <section className="border-t border-border bg-surface py-16">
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
              {features.map((f) => {
                const Icon = f.icon;
                return (
                  <div
                    key={f.title}
                    className="rounded-2xl border border-border bg-bg p-5 transition hover:border-primary/40 hover:shadow-sm"
                  >
                    <span className="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-primary/10 text-primary">
                      <Icon className="h-5 w-5" />
                    </span>
                    <h3 className="mt-4 text-base font-semibold">{f.title}</h3>
                    <p className="mt-1.5 text-sm leading-relaxed text-muted">{f.desc}</p>
                  </div>
                );
              })}
            </div>
          </div>
        </section>

        {/* Footer CTA */}
        <section className="border-t border-border bg-bg py-14">
          <div className="mx-auto flex max-w-4xl flex-col items-center gap-5 px-4 text-center sm:px-6">
            <h2 className="text-2xl font-bold tracking-tight sm:text-3xl">
              Sẵn sàng tổ chức lịch trình gọn gàng hơn?
            </h2>
            <Link
              to="/register"
              className="inline-flex items-center gap-2 rounded-xl bg-primary px-6 py-3 text-sm font-semibold text-white shadow-sm transition hover:bg-primary-hover"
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
