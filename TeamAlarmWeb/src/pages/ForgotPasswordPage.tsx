import { type FormEvent, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ArrowLeft, KeyRound, Loader2, Mail } from 'lucide-react';
import { apiClient, ApiRequestError } from '../lib/apiClient';
import { useAppStore } from '../store/useAppStore';
import { AuthSpatialLayout } from '../components/layout/AuthSpatialLayout';

export function ForgotPasswordPage() {
  const navigate = useNavigate();
  const appConfig = useAppStore((s) => s.appConfig);

  const [step, setStep] = useState<'request' | 'reset'>('request');
  const [identifier, setIdentifier] = useState('');
  const [infoMessage, setInfoMessage] = useState('');
  const [otp, setOtp] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [cooldown, setCooldown] = useState(0);
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const disabledOnServer = appConfig.passwordResetEnabled === false;

  useEffect(() => {
    if (cooldown <= 0) return;
    const timer = window.setInterval(() => {
      setCooldown((prev) => (prev <= 1 ? 0 : prev - 1));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [cooldown]);

  const handleRequestOtp = async (e?: FormEvent) => {
    e?.preventDefault();
    setError('');
    const trimmed = identifier.trim();
    if (!trimmed) {
      setError('Vui lòng nhập email hoặc tên đăng nhập.');
      return;
    }
    setSubmitting(true);
    try {
      const res = await apiClient.forgotPassword({ usernameOrEmail: trimmed });
      setInfoMessage(res.message);
      setCooldown(res.cooldownSeconds || 60);
      setStep('reset');
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setError(err.message);
        const retryAfter = Number(err.details?.retryAfterSeconds || 0);
        if (retryAfter > 0) {
          setCooldown(retryAfter);
        }
      } else {
        setError('Không thể kết nối tới máy chủ. Vui lòng thử lại.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handleResetPassword = async (e: FormEvent) => {
    e.preventDefault();
    setError('');
    if (!/^\d{6}$/.test(otp)) {
      setError('Mã OTP phải gồm đúng 6 chữ số.');
      return;
    }
    if (newPassword.length < 6) {
      setError('Mật khẩu mới phải có ít nhất 6 ký tự.');
      return;
    }
    if (newPassword !== confirmPassword) {
      setError('Mật khẩu xác nhận không khớp.');
      return;
    }
    setSubmitting(true);
    try {
      await apiClient.resetPassword({
        usernameOrEmail: identifier.trim(),
        otp,
        newPassword,
      });
      navigate('/login', {
        replace: true,
        state: {
          message: 'Đặt lại mật khẩu thành công! Vui lòng đăng nhập bằng mật khẩu mới.',
          variant: 'success',
        },
      });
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
      headline="Khôi phục quyền truy cập an toàn bằng mã OTP."
      subline="Mã OTP 6 chữ số lưu dạng băm HMAC-SHA256, đặt lại mật khẩu tự động thu hồi mọi phiên cũ."
    >
      <h1 className="text-center text-2xl font-bold tracking-tight">Quên mật khẩu</h1>
      <p className="mt-1.5 text-center text-sm text-muted">
        {step === 'request'
          ? 'Nhập email hoặc tên đăng nhập để nhận mã OTP 6 chữ số'
          : 'Nhập mã OTP và đặt mật khẩu mới cho tài khoản của bạn'}
      </p>

      {disabledOnServer ? (
        <div className="mt-6 space-y-4">
          <div className="rounded-xl border border-warning/40 bg-amber-500/10 px-4 py-3 text-sm text-amber-900 dark:text-amber-200">
            Máy chủ hiện chưa cấu hình dịch vụ gửi email khôi phục mật khẩu. Vui lòng liên hệ quản trị viên để được hỗ trợ.
          </div>
          <Link
            to="/login"
            className="flex w-full items-center justify-center gap-2 rounded-xl border border-border bg-bg/80 py-2.5 text-sm font-semibold text-fg transition hover:bg-surface-2"
          >
            <ArrowLeft className="h-4 w-4" /> Quay lại đăng nhập
          </Link>
        </div>
      ) : (
        <>
          {error && (
            <div
              role="alert"
              className="mt-5 rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2.5 text-sm text-danger"
            >
              {error}
            </div>
          )}

          {step === 'reset' && infoMessage && !error && (
            <div className="mt-5 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3.5 py-2.5 text-xs text-emerald-800 dark:text-emerald-200">
              {infoMessage}
              {appConfig.appEnv !== 'production' && !appConfig.mailEnabled && (
                <div className="mt-1 font-medium text-amber-800 dark:text-amber-200">
                  Môi trường development chưa bật SMTP — xem mã OTP tại console server.
                </div>
              )}
            </div>
          )}

          {step === 'request' ? (
            <form onSubmit={handleRequestOtp} className="mt-6 space-y-4">
              <div>
                <label htmlFor="fp-identifier" className="mb-1.5 block text-sm font-medium">
                  Email hoặc Tên đăng nhập
                </label>
                <div className="relative">
                  <Mail className="pointer-events-none absolute left-3.5 top-3 h-4 w-4 text-muted" />
                  <input
                    id="fp-identifier"
                    type="text"
                    required
                    autoComplete="username"
                    value={identifier}
                    onChange={(e) => setIdentifier(e.target.value)}
                    placeholder="ten@domain.com hoặc alice"
                    className="w-full rounded-xl border border-border bg-bg/80 py-2.5 pl-10 pr-3.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
                  />
                </div>
              </div>

              <button
                type="submit"
                disabled={submitting || cooldown > 0}
                className="ta-btn-primary flex w-full items-center justify-center gap-2 rounded-xl py-2.5 text-sm font-semibold disabled:opacity-60"
              >
                {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
                {cooldown > 0 ? `Vui lòng chờ (${cooldown}s)` : 'Gửi mã OTP'}
              </button>
            </form>
          ) : (
            <form onSubmit={handleResetPassword} className="mt-6 space-y-4">
              <div className="flex items-center justify-between rounded-xl border border-border bg-bg/80 px-3.5 py-2 text-xs">
                <span className="truncate font-medium text-fg">{identifier}</span>
                <button
                  type="button"
                  onClick={() => {
                    setStep('request');
                    setError('');
                  }}
                  className="ml-2 shrink-0 font-semibold text-primary hover:underline"
                >
                  Đổi tài khoản
                </button>
              </div>

              <div>
                <div className="mb-1.5 flex items-center justify-between">
                  <label htmlFor="fp-otp" className="text-sm font-medium">
                    Mã OTP (6 chữ số)
                  </label>
                  <button
                    type="button"
                    disabled={cooldown > 0 || submitting}
                    onClick={() => void handleRequestOtp()}
                    className="text-xs font-semibold text-primary hover:underline disabled:text-muted disabled:no-underline"
                  >
                    {cooldown > 0 ? `Gửi lại sau ${cooldown}s` : 'Gửi lại mã'}
                  </button>
                </div>
                <input
                  id="fp-otp"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  required
                  maxLength={6}
                  value={otp}
                  onChange={(e) => setOtp(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  placeholder="••••••"
                  className="w-full rounded-xl border border-border bg-bg/80 px-3.5 py-2.5 text-center font-mono text-lg tracking-[0.5em] outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
                />
              </div>

              <div>
                <label htmlFor="fp-new-pwd" className="mb-1.5 block text-sm font-medium">
                  Mật khẩu mới (tối thiểu 6 ký tự)
                </label>
                <div className="relative">
                  <KeyRound className="pointer-events-none absolute left-3.5 top-3 h-4 w-4 text-muted" />
                  <input
                    id="fp-new-pwd"
                    type="password"
                    required
                    minLength={6}
                    autoComplete="new-password"
                    value={newPassword}
                    onChange={(e) => setNewPassword(e.target.value)}
                    placeholder="••••••"
                    className="w-full rounded-xl border border-border bg-bg/80 py-2.5 pl-10 pr-3.5 text-sm outline-none transition focus:border-primary focus:ring-2 focus:ring-primary/20"
                  />
                </div>
              </div>

              <div>
                <label htmlFor="fp-confirm-pwd" className="mb-1.5 block text-sm font-medium">
                  Xác nhận mật khẩu mới
                </label>
                <input
                  id="fp-confirm-pwd"
                  type="password"
                  required
                  minLength={6}
                  autoComplete="new-password"
                  value={confirmPassword}
                  onChange={(e) => setConfirmPassword(e.target.value)}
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
                Đặt lại mật khẩu
              </button>
            </form>
          )}

          <p className="mt-6 text-center text-sm text-muted">
            <Link to="/login" className="inline-flex items-center gap-1 font-semibold text-primary hover:underline">
              <ArrowLeft className="h-3.5 w-3.5" /> Quay lại đăng nhập
            </Link>
          </p>
        </>
      )}
    </AuthSpatialLayout>
  );
}
