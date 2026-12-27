import { Mail, X } from 'lucide-react';
import { useAppStore } from '../../store/useAppStore';
import { wsClient } from '../../lib/wsClient';
import { ROLE_LABELS } from '../../lib/permissions';
import type { GroupInvitation } from '../../types/api';

interface InvitationsModalProps {
  open: boolean;
  onClose: () => void;
  onChanged: () => Promise<void>;
}

export function InvitationsModal({ open, onClose, onChanged }: InvitationsModalProps) {
  const invitations = useAppStore((s) => s.invitations) as unknown as GroupInvitation[];
  const pushToast = useAppStore((s) => s.pushToast);

  if (!open) return null;

  const respond = async (invitationId: number, accept: boolean) => {
    try {
      await wsClient.request(accept ? 'GROUP_INVITE_ACCEPT' : 'GROUP_INVITE_REJECT', {
        invitationId,
      });
      pushToast(accept ? 'Đã tham gia nhóm!' : 'Đã từ chối lời mời.', accept ? 'success' : 'info');
      await onChanged();
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xử lý lời mời', 'error');
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
      <div className="fixed inset-0 bg-black/40 backdrop-blur-[1px]" onClick={onClose} />
      <div
        role="dialog"
        aria-modal="true"
        className="relative z-10 w-full max-w-lg rounded-2xl border border-border bg-surface shadow-2xl"
      >
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <Mail className="h-4 w-4 text-primary" />
            <h2 className="text-base font-semibold">Lời mời tham gia nhóm</h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="max-h-96 overflow-y-auto p-5">
          {invitations.length === 0 ? (
            <div className="py-10 text-center text-sm text-muted">
              Bạn không có lời mời nào đang chờ xử lý.
            </div>
          ) : (
            <div className="space-y-3">
              {invitations.map((inv) => (
                <div
                  key={inv.id}
                  className="flex flex-col justify-between gap-3 rounded-xl border border-border bg-bg p-4 sm:flex-row sm:items-center"
                >
                  <div>
                    <div className="font-semibold text-fg">{inv.groupName || `Nhóm #${inv.groupId}`}</div>
                    <div className="mt-1 text-xs text-muted">
                      Từ <span className="font-medium text-fg">{inv.inviterFullName || inv.inviterUsername}</span> •
                      Vai trò: <span className="font-medium text-primary">{ROLE_LABELS[inv.intendedRole] || inv.intendedRole}</span>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-2">
                    <button
                      type="button"
                      onClick={() => respond(inv.id, false)}
                      className="rounded-lg border border-border px-3 py-1.5 text-xs font-medium text-muted transition hover:bg-surface-2 hover:text-fg"
                    >
                      Từ chối
                    </button>
                    <button
                      type="button"
                      onClick={() => respond(inv.id, true)}
                      className="rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-primary-hover"
                    >
                      Chấp nhận
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
