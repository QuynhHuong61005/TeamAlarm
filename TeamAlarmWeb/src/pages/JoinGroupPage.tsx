import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ArrowRight, CheckCircle2, Clock, Loader2, ShieldAlert, Users } from 'lucide-react';
import { apiClient, ApiRequestError } from '../lib/apiClient';
import { formatDateTimeVN } from '../lib/dateUtils';
import { useAppStore } from '../store/useAppStore';
import { AuthSpatialLayout } from '../components/layout/AuthSpatialLayout';
import type { InviteLinkPreview } from '../types/api';

interface JoinGroupPageProps {
  onRefreshWorkspace: () => Promise<void>;
}

export function JoinGroupPage({ onRefreshWorkspace }: JoinGroupPageProps) {
  const { code = '' } = useParams<{ code: string }>();
  const navigate = useNavigate();
  const user = useAppStore((s) => s.user);
  const pushToast = useAppStore((s) => s.pushToast);

  const [preview, setPreview] = useState<InviteLinkPreview | null>(null);
  const [loading, setLoading] = useState(true);
  const [joining, setJoining] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    apiClient
      .previewInviteLink(code)
      .then((res) => {
        if (active) setPreview(res);
      })
      .catch((err) => {
        if (active) {
          setError(err instanceof ApiRequestError ? err.message : 'Không thể kiểm tra mã mời.');
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [code]);

  const handleJoin = async () => {
    if (!preview?.code) return;
    setJoining(true);
    setError('');
    try {
      const res = await apiClient.joinByInviteCode(preview.code);
      await onRefreshWorkspace();
      pushToast(
        res.alreadyMember
          ? `Bạn đã là thành viên của nhóm "${res.group.name}".`
          : `Đã tham gia nhóm "${res.group.name}"!`,
        res.alreadyMember ? 'info' : 'success',
      );
      navigate(`/app/groups/${res.group.id}`, { replace: true });
    } catch (err) {
      setError(err instanceof ApiRequestError ? err.message : 'Không thể tham gia nhóm.');
    } finally {
      setJoining(false);
    }
  };

  const redirectTarget = `/join/${encodeURIComponent(code)}`;

  return (
    <AuthSpatialLayout
      headline="Tham gia không gian làm việc của nhóm bạn."
      subline="Lời mời được bảo vệ bằng giới hạn lượt dùng, thời hạn tự động và kiểm soát vai trò ngay từ lúc tham gia."
    >
      {loading ? (
        <div className="flex flex-col items-center py-10 text-muted">
          <Loader2 className="h-6 w-6 animate-spin text-primary" />
          <p className="mt-2 text-sm">Đang kiểm tra mã mời...</p>
        </div>
      ) : !preview || !preview.valid ? (
        <div className="space-y-4 text-center">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-danger/10 text-danger">
            <ShieldAlert className="h-6 w-6" />
          </div>
          <h1 className="text-lg font-semibold">Không thể tham gia nhóm</h1>
          <p className="text-sm text-muted">
            {error || preview?.reason || 'Link mời không hợp lệ hoặc đã hết hạn.'}
          </p>
          <Link
            to={user ? '/app/groups' : '/login'}
            className="ta-btn-primary inline-flex items-center justify-center gap-1.5 rounded-xl px-5 py-2.5 text-sm font-semibold"
          >
            {user ? 'Về trang Nhóm của tôi' : 'Đăng nhập'}
          </Link>
        </div>
      ) : (
        <div className="space-y-5">
          <div className="text-center">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-primary/10 px-3 py-1 text-xs font-semibold text-primary">
              <Users className="h-3.5 w-3.5" /> Lời mời tham gia nhóm
            </span>
            <h1 className="mt-3 text-xl font-bold">{preview.groupName}</h1>
            {preview.groupDescription && (
              <p className="mt-1.5 text-sm text-muted">{preview.groupDescription}</p>
            )}
          </div>

          <div className="grid grid-cols-2 gap-2.5 rounded-xl border border-border bg-bg/80 p-3 text-xs">
            <div>
              <div className="text-muted">Vai trò khi vào</div>
              <div className="mt-0.5 font-semibold text-fg">{preview.intendedRole}</div>
            </div>
            <div>
              <div className="text-muted">Số thành viên</div>
              <div className="mt-0.5 font-semibold text-fg">{preview.memberCount} người</div>
            </div>
            {preview.expiresAt && (
              <div className="col-span-2 flex items-center gap-1.5 border-t border-border pt-2 text-muted">
                <Clock className="h-3.5 w-3.5" />
                Hết hạn: <span className="font-medium text-fg">{formatDateTimeVN(preview.expiresAt)}</span>
              </div>
            )}
            {preview.remainingUses != null && (
              <div className="col-span-2 text-muted">
                Lượt tham gia còn lại: <span className="font-semibold text-fg">{preview.remainingUses}</span>
              </div>
            )}
          </div>

          {error && (
            <div className="rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2 text-xs text-danger">
              {error}
            </div>
          )}

          {user ? (
            <button
              type="button"
              disabled={joining}
              onClick={handleJoin}
              className="ta-btn-primary flex w-full items-center justify-center gap-2 rounded-xl py-2.5 text-sm font-semibold disabled:opacity-60"
            >
              {joining ? (
                <Loader2 className="h-4 w-4 animate-spin" />
              ) : (
                <CheckCircle2 className="h-4 w-4" />
              )}
              Tham gia nhóm ngay
            </button>
          ) : (
            <div className="space-y-2.5">
              <Link
                to={`/login?redirect=${encodeURIComponent(redirectTarget)}`}
                className="ta-btn-primary flex w-full items-center justify-center gap-2 rounded-xl py-2.5 text-sm font-semibold"
              >
                Đăng nhập để tham gia <ArrowRight className="h-4 w-4" />
              </Link>
              <Link
                to={`/register?redirect=${encodeURIComponent(redirectTarget)}`}
                className="flex w-full items-center justify-center gap-2 rounded-xl border border-border bg-bg/80 py-2.5 text-sm font-semibold text-fg transition hover:bg-surface-2"
              >
                Chưa có tài khoản? Đăng ký ngay
              </Link>
            </div>
          )}
        </div>
      )}
    </AuthSpatialLayout>
  );
}
