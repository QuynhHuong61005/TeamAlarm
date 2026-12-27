import { type FormEvent, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { apiClient, ApiRequestError } from '../lib/apiClient';
import { unlockAudio } from '../lib/alarmAudio';
import { useAppStore } from '../store/useAppStore';
import { AuthSpatialLayout } from '../components/layout/AuthSpatialLayout';

interface RegisterPageProps {
  onAuthenticated: () => Promise<void>;
}

export function RegisterPage({ onAuthenticated }: RegisterPageProps) {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const pushToast = useAppStore((s) => s.pushToast);

  const rawRedirect = searchParams.get('redirect') || '';
  const safeRedirect = rawRedirect.startsWith('/') && !rawRedirect.startsWith('//') ? rawRedirect : '/app/today';

  const [fullName, setFullName] = useState('');
  const [username, setUsername] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    unlockAudio();
    setError('');
    setSubmitting(true);
    try {
      await apiClient.register({
        fullName: fullName.trim(),
        username: username.trim(),
        email: email.trim(),
        password,
      });
      await onAuthenticated();
      pushToast('Tạo tài khoản thành công! Chào mừng bạn đến với TeamAlarm.', 'success');
      navigate(safeRedirect, { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setError(err.message);
      } else {
        setError('Không thể kết nối tới máy chủ. Vui lòng thử lại.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <AuthSpatialLayout
      headline="Bắt đầu đồng bộ lịch trình nhóm chỉ trong 30 giây."
      subline="Tạo nhóm, mời thành viên qua đường dẫn bí mật, bình chọn giờ họp và nhận báo thức đồng bộ."
    >
      <h1 className="text-center text-2xl font-bold tracking-tight">Tạo tài khoản mới</h1>
      <p className="mt-1.5 text-center text-sm text-muted">
        Bắt đầu sắp xếp lịch trình cá nhân và nhóm miễn phí
      </p>

      {error && (
        <div
          role="alert"
          className="mt-5 rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2.5 text-sm text-danger"
        >
          {error}
        </div>
      )}

      <form onSubmit={handleSubmit} className="mt-6 space-y-4">
        <div>
          <label htmlFor="reg-fullname" className="mb-1.5 block text-sm font-medium">
            Họ và tên
          </label>
          <input
            id="reg-fullname"
            type="text"
            required
            value={fullName}
            onChange={(e) => setFullName(e.target.value)}
            placeholder="Nguyễn Văn A"
            className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
          />
        </div>

        <div>
          <label htmlFor="reg-username" className="mb-1.5 block text-sm font-medium">
            Tên đăng nhập
          </label>
          <input
            id="reg-username"
            type="text"
            required
            minLength={3}
            maxLength={50}
            pattern="[a-zA-Z0-9._\-]{3,50}"
            autoComplete="username"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            placeholder="3–50 ký tự (chữ, số, . _ -)"
            className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
          />
        </div>

        <div>
          <label htmlFor="reg-email" className="mb-1.5 block text-sm font-medium">
            Email
          </label>
          <input
            id="reg-email"
            type="email"
            required
            autoComplete="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="ban@domain.com"
            className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
          />
        </div>

        <div>
          <label htmlFor="reg-password" className="mb-1.5 block text-sm font-medium">
            Mật khẩu (tối thiểu 6 ký tự)
          </label>
          <input
            id="reg-password"
            type="password"
            required
            minLength={6}
            autoComplete="new-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            placeholder="••••••"
            className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
          />
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="ta-btn-primary flex w-full items-center justify-center gap-2 rounded-xl py-2.5 text-sm font-semibold disabled:opacity-60"
        >
          {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
          Tạo tài khoản
        </button>
      </form>

      <p className="mt-6 text-center text-sm text-muted">
        Đã có tài khoản?{' '}
        <Link
          to={rawRedirect ? `/login?redirect=${encodeURIComponent(safeRedirect)}` : '/login'}
          className="font-semibold text-primary hover:underline"
        >
          Đăng nhập
        </Link>
      </p>
    </AuthSpatialLayout>
  );
}
