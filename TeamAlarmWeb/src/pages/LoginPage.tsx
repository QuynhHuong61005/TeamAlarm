import { type FormEvent, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { apiClient, ApiRequestError } from '../lib/apiClient';
import { unlockAudio } from '../lib/alarmAudio';
import { AuthSpatialLayout } from '../components/layout/AuthSpatialLayout';

interface LoginPageProps {
  onAuthenticated: () => Promise<void>;
}

export function LoginPage({ onAuthenticated }: LoginPageProps) {
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams] = useSearchParams();

  const rawRedirect = searchParams.get('redirect') || '';
  const safeRedirect = rawRedirect.startsWith('/') && !rawRedirect.startsWith('//') ? rawRedirect : '/app/today';

  const locState = location.state as { message?: string; variant?: 'success' | 'error' } | null;
  const initialBanner = locState?.message || '';
  const initialVariant = locState?.variant === 'success' ? 'success' : 'error';

  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [banner, setBanner] = useState<{ message: string; variant: 'success' | 'error' } | null>(
    initialBanner ? { message: initialBanner, variant: initialVariant } : null,
  );
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    unlockAudio();
    setBanner(null);
    setSubmitting(true);
    try {
      await apiClient.login({
        usernameOrEmail: identifier.trim(),
        password,
      });
      await onAuthenticated();
      navigate(safeRedirect, { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setBanner({ message: err.message, variant: 'error' });
      } else {
        setBanner({ message: 'Không thể kết nối tới máy chủ. Vui lòng thử lại.', variant: 'error' });
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <AuthSpatialLayout>
      <h1 className="text-center text-2xl font-bold tracking-tight">Đăng nhập</h1>
      <p className="mt-1.5 text-center text-sm text-muted">
        Chào mừng trở lại không gian lịch làm việc của bạn
      </p>

      {banner && (
        <div
          role="alert"
          className={`mt-5 rounded-xl border px-3.5 py-2.5 text-sm ${
            banner.variant === 'success'
              ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-800 dark:text-emerald-200'
              : 'border-danger/30 bg-danger/10 text-danger'
          }`}
        >
          {banner.message}
        </div>
      )}

      <form onSubmit={handleSubmit} className="mt-6 space-y-4">
        <div>
          <label htmlFor="login-identifier" className="mb-1.5 block text-sm font-medium">
            Tên đăng nhập hoặc Email
          </label>
          <input
            id="login-identifier"
            type="text"
            required
            autoComplete="username"
            value={identifier}
            onChange={(e) => setIdentifier(e.target.value)}
            placeholder="ten@domain.com"
            className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
          />
        </div>

        <div>
          <div className="mb-1.5 flex items-center justify-between">
            <label htmlFor="login-password" className="text-sm font-medium">
              Mật khẩu
            </label>
            <Link
              to="/forgot-password"
              className="text-xs font-semibold text-primary hover:underline"
            >
              Quên mật khẩu?
            </Link>
          </div>
          <input
            id="login-password"
            type="password"
            required
            autoComplete="current-password"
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
          Đăng nhập
        </button>
      </form>

      <p className="mt-6 text-center text-sm text-muted">
        Chưa có tài khoản?{' '}
        <Link
          to={rawRedirect ? `/register?redirect=${encodeURIComponent(safeRedirect)}` : '/register'}
          className="font-semibold text-primary hover:underline"
        >
          Đăng ký miễn phí
        </Link>
      </p>
    </AuthSpatialLayout>
  );
}
