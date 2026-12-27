import { type FormEvent, useState } from 'react';
import { Bell, Loader2, Lock, User as UserIcon, Volume2 } from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { apiClient, ApiRequestError } from '../lib/apiClient';
import { wsClient } from '../lib/wsClient';
import { playAlarmChime, requestBrowserNotificationPermission } from '../lib/alarmAudio';
import { getInitials } from '../lib/dateUtils';
import type { User } from '../types/api';

export function SettingsPage() {
  const user = useAppStore((s) => s.user);
  const setUser = useAppStore((s) => s.setUser);
  const pushToast = useAppStore((s) => s.pushToast);

  const [fullName, setFullName] = useState(user?.fullName || '');
  const [avatarUrl, setAvatarUrl] = useState(user?.avatarUrl || '');
  const [avatarBroken, setAvatarBroken] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);

  const [oldPassword, setOldPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [savingPwd, setSavingPwd] = useState(false);
  const [pwdError, setPwdError] = useState('');

  const handleSaveProfile = async (e: FormEvent) => {
    e.preventDefault();
    setSavingProfile(true);
    try {
      const resp = await wsClient.request<{ user: User }>('USER_UPDATE_PROFILE', {
        fullName: fullName.trim(),
        avatarUrl: avatarUrl.trim() || null,
      });
      setUser(resp.data.user);
      setAvatarBroken(false);
      pushToast('Đã cập nhật hồ sơ cá nhân!', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật hồ sơ', 'error');
    } finally {
      setSavingProfile(false);
    }
  };

  const handleChangePassword = async (e: FormEvent) => {
    e.preventDefault();
    setPwdError('');
    setSavingPwd(true);
    try {
      const res = await apiClient.changePassword(
        { oldPassword, newPassword },
        wsClient.getSessionId(),
      );
      setUser(res.user);
      setOldPassword('');
      setNewPassword('');
      pushToast('Đổi mật khẩu thành công! Các phiên cũ khác đã bị đăng xuất.', 'success');
    } catch (err) {
      setPwdError(
        err instanceof ApiRequestError
          ? err.message
          : 'Không thể đổi mật khẩu. Vui lòng thử lại.',
      );
    } finally {
      setSavingPwd(false);
    }
  };

  const handleEnableNotifications = async () => {
    const perm = await requestBrowserNotificationPermission();
    pushToast(
      perm === 'granted'
        ? 'Đã bật thông báo trình duyệt!'
        : `Trạng thái thông báo trình duyệt: ${perm}`,
      perm === 'granted' ? 'success' : 'info',
    );
  };

  return (
    <div className="flex-1 overflow-y-auto p-4 sm:p-6">
      <div className="mx-auto max-w-2xl space-y-6">
        <div>
          <h1 className="text-xl font-bold">Cài đặt &amp; Bảo mật</h1>
          <p className="mt-0.5 text-sm text-muted">
            Quản lý thông tin tài khoản, âm thanh báo thức và mật khẩu đăng nhập.
          </p>
        </div>

        {/* Profile Card */}
        <form
          onSubmit={handleSaveProfile}
          className="space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <h2 className="flex items-center gap-2 text-sm font-semibold">
            <UserIcon className="h-4 w-4 text-primary" /> Hồ sơ cá nhân
          </h2>

          <div className="flex items-center gap-4">
            {avatarUrl && !avatarBroken ? (
              <img
                src={avatarUrl}
                alt={fullName}
                onError={() => setAvatarBroken(true)}
                className="h-14 w-14 rounded-full object-cover ring-2 ring-border"
              />
            ) : (
              <div className="flex h-14 w-14 items-center justify-center rounded-full bg-primary/15 text-base font-bold text-primary">
                {getInitials(fullName || user?.username)}
              </div>
            )}
            <div className="text-xs text-muted">
              <div className="text-sm font-semibold text-fg">@{user?.username}</div>
              <div>{user?.email}</div>
            </div>
          </div>

          <div className="space-y-3">
            <div>
              <label htmlFor="st-fullname" className="mb-1 block text-xs font-semibold text-muted">
                Họ và tên
              </label>
              <input
                id="st-fullname"
                type="text"
                required
                value={fullName}
                onChange={(e) => setFullName(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary"
              />
            </div>

            <div>
              <label htmlFor="st-avatar" className="mb-1 block text-xs font-semibold text-muted">
                URL ảnh đại diện (tùy chọn)
              </label>
              <input
                id="st-avatar"
                type="url"
                value={avatarUrl}
                onChange={(e) => {
                  setAvatarBroken(false);
                  setAvatarUrl(e.target.value);
                }}
                placeholder="https://..."
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary"
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={savingProfile}
            className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
          >
            {savingProfile && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            Cập nhật hồ sơ
          </button>
        </form>

        {/* Notifications Card */}
        <div className="space-y-3 rounded-2xl border border-border bg-surface p-5">
          <h2 className="flex items-center gap-2 text-sm font-semibold">
            <Bell className="h-4 w-4 text-primary" /> Thông báo &amp; Âm thanh báo thức
          </h2>
          <p className="text-xs text-muted">
            Cho phép trình duyệt hiển thị cảnh báo và thử âm thanh chuông để chắc chắn bạn nghe thấy khi đến giờ họp.
          </p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={handleEnableNotifications}
              className="rounded-xl border border-border bg-bg px-4 py-2 text-xs font-semibold text-fg transition hover:bg-surface-2"
            >
              Bật thông báo trình duyệt
            </button>
            <button
              type="button"
              onClick={playAlarmChime}
              className="inline-flex items-center gap-1.5 rounded-xl border border-primary/30 bg-primary/10 px-4 py-2 text-xs font-semibold text-primary transition hover:bg-primary/20"
            >
              <Volume2 className="h-4 w-4" /> Thử chuông báo thức
            </button>
          </div>
        </div>

        {/* Password Card */}
        <form
          onSubmit={handleChangePassword}
          className="space-y-4 rounded-2xl border border-border bg-surface p-5"
        >
          <div>
            <h2 className="flex items-center gap-2 text-sm font-semibold">
              <Lock className="h-4 w-4 text-primary" /> Đổi mật khẩu
            </h2>
            <p className="mt-1 text-xs text-muted">
              Khi đổi mật khẩu, toàn bộ các tab và thiết bị khác đang đăng nhập sẽ bị thu hồi phiên ngay lập tức.
            </p>
          </div>

          {pwdError && (
            <div className="rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2 text-xs text-danger">
              {pwdError}
            </div>
          )}

          <div className="space-y-3">
            <div>
              <label htmlFor="st-old-pwd" className="mb-1 block text-xs font-semibold text-muted">
                Mật khẩu hiện tại
              </label>
              <input
                id="st-old-pwd"
                type="password"
                required
                value={oldPassword}
                onChange={(e) => setOldPassword(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary"
              />
            </div>
            <div>
              <label htmlFor="st-new-pwd" className="mb-1 block text-xs font-semibold text-muted">
                Mật khẩu mới (tối thiểu 6 ký tự)
              </label>
              <input
                id="st-new-pwd"
                type="password"
                required
                minLength={6}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                className="w-full rounded-xl border border-border bg-bg px-3.5 py-2 text-sm outline-none focus:border-primary"
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={savingPwd}
            className="inline-flex items-center gap-1.5 rounded-xl border border-warning/50 bg-amber-500/15 px-4 py-2 text-xs font-semibold text-amber-900 transition hover:bg-amber-500/25 disabled:opacity-60 dark:text-amber-200"
          >
            {savingPwd && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            Đổi mật khẩu
          </button>
        </form>
      </div>
    </div>
  );
}
