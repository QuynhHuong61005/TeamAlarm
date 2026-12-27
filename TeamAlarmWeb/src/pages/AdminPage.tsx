import { useCallback, useEffect, useMemo, useState } from 'react';
import { Navigate } from 'react-router-dom';
import { Loader2, Lock, Search, Shield, Unlock } from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { wsClient } from '../lib/wsClient';
import { UserAvatar } from '../components/common/UserAvatar';
import { PageTransition } from '../components/motion/MotionPrimitives';
import type { User, UserStatus } from '../types/api';

export function AdminPage() {
  const currentUser = useAppStore((s) => s.user);
  const pushToast = useAppStore((s) => s.pushToast);

  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ACTIVE' | 'LOCKED'>('ALL');

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const resp = await wsClient.request<{ users: User[] }>('ADMIN_LIST_USERS', {});
      setUsers(resp.data.users || []);
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tải danh sách người dùng', 'error');
    } finally {
      setLoading(false);
    }
  }, [pushToast]);

  useEffect(() => {
    if (currentUser?.systemRole === 'SUPER_ADMIN') {
      loadUsers();
    }
  }, [currentUser?.systemRole, loadUsers]);

  const filtered = useMemo(() => {
    const kw = search.trim().toLowerCase();
    return users.filter((u) => {
      if (statusFilter !== 'ALL' && u.status !== statusFilter) return false;
      if (!kw) return true;
      return (
        u.username.toLowerCase().includes(kw) ||
        u.email.toLowerCase().includes(kw) ||
        u.fullName.toLowerCase().includes(kw)
      );
    });
  }, [users, search, statusFilter]);

  if (currentUser?.systemRole !== 'SUPER_ADMIN') {
    return <Navigate to="/app/calendar" replace />;
  }

  const toggleStatus = async (target: User) => {
    const nextStatus: UserStatus = target.status === 'LOCKED' ? 'ACTIVE' : 'LOCKED';
    if (
      nextStatus === 'LOCKED' &&
      !window.confirm(
        `Khóa tài khoản "${target.username}"? Mọi phiên đang đăng nhập của người dùng sẽ bị thu hồi (FORCE_LOGOUT) ngay lập tức.`,
      )
    ) {
      return;
    }
    try {
      const resp = await wsClient.request<{ user: User }>('ADMIN_SET_USER_STATUS', {
        targetUserId: target.id,
        status: nextStatus,
      });
      setUsers((prev) => prev.map((u) => (u.id === target.id ? resp.data.user : u)));
      pushToast(
        nextStatus === 'LOCKED'
          ? `Đã khóa tài khoản ${target.username}.`
          : `Đã mở khóa tài khoản ${target.username}.`,
        'success',
      );
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật trạng thái', 'error');
    }
  };

  return (
    <div className="ta-mesh-subtle flex-1 overflow-y-auto p-4 sm:p-6">
      <PageTransition className="mx-auto max-w-5xl space-y-5">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-bold">
            <Shield className="h-5 w-5 text-primary" /> Quản trị Tài khoản Hệ thống
          </h1>
          <p className="mt-0.5 text-sm text-muted">
            Khóa tài khoản sẽ ngắt kết nối WebSocket (FORCE_LOGOUT) của người dùng ngay lập tức.
          </p>
        </div>

        <div className="flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-muted" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Tìm theo username, họ tên hoặc email..."
              className="w-full rounded-xl border border-border bg-surface py-2 pl-9 pr-3 text-sm outline-none focus:border-primary"
            />
          </div>
          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as 'ALL' | 'ACTIVE' | 'LOCKED')}
            className="rounded-xl border border-border bg-surface px-3 py-2 text-sm outline-none focus:border-primary"
          >
            <option value="ALL">Tất cả trạng thái</option>
            <option value="ACTIVE">Đang hoạt động (ACTIVE)</option>
            <option value="LOCKED">Đã khóa (LOCKED)</option>
          </select>
        </div>

        <div className="ta-card-elevated overflow-hidden rounded-2xl">
          {loading ? (
            <div className="flex items-center justify-center py-16 text-sm text-muted">
              <Loader2 className="mr-2 h-4 w-4 animate-spin" /> Đang tải người dùng...
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-sm">
                <thead className="border-b border-border bg-surface-2/60 text-xs font-semibold uppercase tracking-wider text-muted">
                  <tr>
                    <th className="px-4 py-3">ID</th>
                    <th className="px-4 py-3">Tài khoản</th>
                    <th className="px-4 py-3">Họ tên</th>
                    <th className="px-4 py-3">Email</th>
                    <th className="px-4 py-3">Quyền</th>
                    <th className="px-4 py-3">Trạng thái</th>
                    <th className="px-4 py-3 text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {filtered.map((u) => {
                    const isSelf = Number(u.id) === Number(currentUser.id);
                    const locked = u.status === 'LOCKED';
                    return (
                      <tr key={u.id} className="hover:bg-bg/60">
                        <td className="px-4 py-3 text-xs text-muted">#{u.id}</td>
                        <td className="px-4 py-3 font-medium">
                          <span className="inline-flex items-center gap-2">
                            <UserAvatar
                              userId={u.id}
                              avatarUrl={u.avatarUrl}
                              name={u.fullName || u.username}
                              size="sm"
                            />
                            <span>{u.username}</span>
                          </span>
                        </td>
                        <td className="px-4 py-3">{u.fullName}</td>
                        <td className="px-4 py-3 text-muted">{u.email}</td>
                        <td className="px-4 py-3">
                          <span className="rounded bg-surface-2 px-2 py-0.5 text-xs font-semibold">
                            {u.systemRole}
                          </span>
                        </td>
                        <td className="px-4 py-3">
                          <span
                            className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                              locked
                                ? 'bg-danger/15 text-danger'
                                : 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                            }`}
                          >
                            {u.status}
                          </span>
                        </td>
                        <td className="px-4 py-3 text-right">
                          {isSelf ? (
                            <span className="text-xs text-muted">—</span>
                          ) : (
                            <button
                              type="button"
                              onClick={() => toggleStatus(u)}
                              className={`inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-xs font-semibold transition ${
                                locked
                                  ? 'bg-emerald-500/15 text-emerald-700 hover:bg-emerald-500/25 dark:text-emerald-300'
                                  : 'bg-danger/10 text-danger hover:bg-danger/20'
                              }`}
                            >
                              {locked ? (
                                <>
                                  <Unlock className="h-3.5 w-3.5" /> Mở khóa
                                </>
                              ) : (
                                <>
                                  <Lock className="h-3.5 w-3.5" /> Khóa
                                </>
                              )}
                            </button>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </PageTransition>
    </div>
  );
}
