import { type FormEvent, useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
  Crown,
  Loader2,
  LogOut,
  Plus,
  Search,
  Trash2,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { wsClient } from '../lib/wsClient';
import {
  ROLE_LABELS,
  canChangeMemberRole,
  canManageMembers,
} from '../lib/permissions';
import { getInitials } from '../lib/dateUtils';
import type {
  GroupInvitation,
  GroupMember,
  GroupRoleCode,
  GroupSummary,
  User,
} from '../types/api';

interface GroupsPageProps {
  onRefreshWorkspace: () => Promise<void>;
}

export function GroupsPage({ onRefreshWorkspace }: GroupsPageProps) {
  const { groupId: groupIdParam } = useParams();
  const navigate = useNavigate();

  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const groupOnlineIds = useAppStore((s) => s.groupOnlineIds);
  const pushToast = useAppStore((s) => s.pushToast);

  const groupList = Array.from(groups.values());
  const activeGroupId = groupIdParam
    ? Number(groupIdParam)
    : groupList[0]?.id ?? null;

  const [detailGroup, setDetailGroup] = useState<GroupSummary | null>(null);
  const [members, setMembers] = useState<GroupMember[]>([]);
  const [pendingInvites, setPendingInvites] = useState<GroupInvitation[]>([]);
  const [loadingDetail, setLoadingDetail] = useState(false);

  // Create group state
  const [showCreate, setShowCreate] = useState(false);
  const [newName, setNewName] = useState('');
  const [newDesc, setNewDesc] = useState('');

  // Edit group state
  const [editName, setEditName] = useState('');
  const [editDesc, setEditDesc] = useState('');

  // Invite search state
  const [inviteQuery, setInviteQuery] = useState('');
  const [searchResults, setSearchResults] = useState<User[]>([]);
  const [inviteRole, setInviteRole] = useState<GroupRoleCode>('EDITOR');
  const [inviting, setInviting] = useState(false);

  const loadDetail = useCallback(async (gid: number) => {
    setLoadingDetail(true);
    try {
      const resp = await wsClient.request<{
        group: GroupSummary;
        members: GroupMember[];
        onlineUserIds: number[];
      }>('GROUP_DETAIL', { groupId: gid });
      const g = resp.data.group;
      setDetailGroup(g);
      setEditName(g.name);
      setEditDesc(g.description || '');
      setMembers(resp.data.members || []);
      useAppStore.getState().setGroupDetail(gid, resp.data.members || [], resp.data.onlineUserIds || []);

      if (canManageMembers(g)) {
        try {
          const invResp = await wsClient.request<{ invitations: GroupInvitation[] }>(
            'GROUP_INVITATIONS_LIST',
            { groupId: gid, status: 'PENDING' },
          );
          setPendingInvites(invResp.data.invitations || []);
        } catch {
          setPendingInvites([]);
        }
      } else {
        setPendingInvites([]);
      }
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tải thông tin nhóm', 'error');
      setDetailGroup(null);
      setMembers([]);
    } finally {
      setLoadingDetail(false);
    }
  }, [pushToast]);

  useEffect(() => {
    if (activeGroupId != null) {
      loadDetail(activeGroupId);
    } else {
      setDetailGroup(null);
      setMembers([]);
      setPendingInvites([]);
    }
  }, [activeGroupId, loadDetail]);

  // Debounced user search for invites
  useEffect(() => {
    const kw = inviteQuery.trim();
    if (!kw || !detailGroup || !canManageMembers(detailGroup)) {
      setSearchResults([]);
      return;
    }
    const timer = window.setTimeout(async () => {
      try {
        const resp = await wsClient.request<{ users: User[] }>('USER_SEARCH', {
          keyword: kw,
          limit: 8,
        });
        const existingIds = new Set(members.map((m) => Number(m.userId)));
        setSearchResults((resp.data.users || []).filter((u) => !existingIds.has(Number(u.id))));
      } catch {
        setSearchResults([]);
      }
    }, 250);
    return () => window.clearTimeout(timer);
  }, [inviteQuery, detailGroup, members]);

  const handleCreateGroup = async (e: FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    try {
      const resp = await wsClient.request<{ group: GroupSummary }>('GROUP_CREATE', {
        name: newName.trim(),
        description: newDesc.trim() || null,
      });
      setNewName('');
      setNewDesc('');
      setShowCreate(false);
      await onRefreshWorkspace();
      pushToast('Đã tạo nhóm mới!', 'success');
      navigate(`/app/groups/${resp.data.group.id}`);
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tạo nhóm', 'error');
    }
  };

  const handleUpdateGroup = async (e: FormEvent) => {
    e.preventDefault();
    if (!detailGroup || !editName.trim()) return;
    try {
      await wsClient.request('GROUP_UPDATE', {
        groupId: detailGroup.id,
        name: editName.trim(),
        description: editDesc.trim() || null,
      });
      await onRefreshWorkspace();
      await loadDetail(detailGroup.id);
      pushToast('Đã cập nhật thông tin nhóm.', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật nhóm', 'error');
    }
  };

  const handleDeleteGroup = async () => {
    if (!detailGroup || !window.confirm(`Xóa nhóm "${detailGroup.name}" và toàn bộ lịch nhóm?`)) return;
    try {
      await wsClient.request('GROUP_DELETE', { groupId: detailGroup.id });
      await onRefreshWorkspace();
      pushToast('Đã xóa nhóm.', 'info');
      navigate('/app/groups');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa nhóm', 'error');
    }
  };

  const handleLeaveGroup = async () => {
    if (!detailGroup || !window.confirm(`Bạn chắc chắn muốn rời nhóm "${detailGroup.name}"?`)) return;
    try {
      await wsClient.request('GROUP_LEAVE', { groupId: detailGroup.id });
      await onRefreshWorkspace();
      pushToast('Đã rời nhóm.', 'info');
      navigate('/app/groups');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể rời nhóm', 'error');
    }
  };

  const handleInvite = async (targetIdentifier: string) => {
    if (!detailGroup || !targetIdentifier.trim()) return;
    setInviting(true);
    try {
      await wsClient.request('GROUP_INVITE', {
        groupId: detailGroup.id,
        targetUsernameOrEmail: targetIdentifier.trim(),
        intendedRole: inviteRole,
      });
      setInviteQuery('');
      setSearchResults([]);
      await loadDetail(detailGroup.id);
      pushToast(`Đã gửi lời mời tới ${targetIdentifier}!`, 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể gửi lời mời', 'error');
    } finally {
      setInviting(false);
    }
  };

  const handleCancelInvite = async (invitationId: number) => {
    if (!detailGroup) return;
    try {
      await wsClient.request('GROUP_INVITE_CANCEL', { invitationId });
      await loadDetail(detailGroup.id);
      pushToast('Đã hủy lời mời.', 'info');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể hủy lời mời', 'error');
    }
  };

  const handleChangeRole = async (targetUserId: number, newRole: GroupRoleCode) => {
    if (!detailGroup) return;
    try {
      await wsClient.request('GROUP_MEMBER_ROLE', {
        groupId: detailGroup.id,
        targetUserId,
        newRole,
      });
      await loadDetail(detailGroup.id);
      pushToast('Đã cập nhật vai trò thành viên.', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể đổi vai trò', 'error');
    }
  };

  const handleRemoveMember = async (targetUserId: number, fullName: string) => {
    if (!detailGroup || !window.confirm(`Xóa ${fullName} khỏi nhóm?`)) return;
    try {
      await wsClient.request('GROUP_MEMBER_REMOVE', {
        groupId: detailGroup.id,
        targetUserId,
      });
      await loadDetail(detailGroup.id);
      await onRefreshWorkspace();
      pushToast(`Đã xóa ${fullName} khỏi nhóm.`, 'info');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa thành viên', 'error');
    }
  };

  const handleTransferOwner = async (newOwnerId: number, fullName: string) => {
    if (
      !detailGroup ||
      !window.confirm(`Chuyển quyền Chủ nhóm (OWNER) cho ${fullName}? Bạn sẽ trở thành Phó nhóm (ADMIN).`)
    ) {
      return;
    }
    try {
      await wsClient.request('GROUP_TRANSFER_OWNER', {
        groupId: detailGroup.id,
        newOwnerId,
      });
      await onRefreshWorkspace();
      await loadDetail(detailGroup.id);
      pushToast(`Đã chuyển quyền Chủ nhóm cho ${fullName}.`, 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể chuyển quyền Chủ nhóm', 'error');
    }
  };

  const onlineSet = activeGroupId != null ? groupOnlineIds.get(activeGroupId) || new Set<number>() : new Set<number>();
  const myRole = detailGroup?.currentUserRole || 'VIEWER';
  const isOwner = myRole === 'OWNER';
  const canManage = detailGroup ? canManageMembers(detailGroup) : false;

  return (
    <div className="flex flex-1 overflow-hidden">
      <div className="mx-auto grid w-full max-w-6xl flex-1 grid-cols-1 gap-6 overflow-y-auto p-4 sm:p-6 md:grid-cols-[280px_1fr]">
        {/* Group list column */}
        <section className="space-y-3">
          <div className="flex items-center justify-between">
            <h1 className="text-lg font-bold">Nhóm của tôi</h1>
            <button
              type="button"
              onClick={() => setShowCreate((v) => !v)}
              className="inline-flex items-center gap-1 rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-primary-hover"
            >
              <Plus className="h-3.5 w-3.5" /> Tạo nhóm
            </button>
          </div>

          {showCreate && (
            <form
              onSubmit={handleCreateGroup}
              className="space-y-2.5 rounded-xl border border-border bg-surface p-3.5 shadow-xs"
            >
              <input
                type="text"
                required
                maxLength={100}
                value={newName}
                onChange={(e) => setNewName(e.target.value)}
                placeholder="Tên nhóm mới *"
                className="w-full rounded-lg border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
              />
              <textarea
                rows={2}
                value={newDesc}
                onChange={(e) => setNewDesc(e.target.value)}
                placeholder="Mô tả ngắn (tùy chọn)"
                className="w-full rounded-lg border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
              />
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setShowCreate(false)}
                  className="rounded-lg px-2.5 py-1.5 text-xs text-muted hover:bg-surface-2"
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  className="rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white hover:bg-primary-hover"
                >
                  Tạo
                </button>
              </div>
            </form>
          )}

          <div className="space-y-1.5">
            {groupList.length === 0 ? (
              <div className="rounded-xl border border-dashed border-border p-6 text-center text-xs text-muted">
                Bạn chưa tham gia nhóm nào. Tạo nhóm mới hoặc kiểm tra mục Lời mời.
              </div>
            ) : (
              groupList.map((g) => {
                const selected = activeGroupId === Number(g.id);
                const online = groupOnlineIds.get(Number(g.id))?.size ?? 0;
                return (
                  <Link
                    key={g.id}
                    to={`/app/groups/${g.id}`}
                    className={`block rounded-xl border p-3.5 transition ${
                      selected
                        ? 'border-primary bg-primary/5'
                        : 'border-border bg-surface hover:bg-surface-2/60'
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="truncate font-semibold text-fg">{g.name}</span>
                      <span className="shrink-0 rounded bg-surface-2 px-1.5 py-0.5 text-[10px] font-semibold text-muted">
                        {g.currentUserRole}
                      </span>
                    </div>
                    <div className="mt-1 flex items-center gap-2 text-xs text-muted">
                      <span
                        className={`h-2 w-2 rounded-full ${online > 0 ? 'bg-success' : 'bg-muted/40'}`}
                      />
                      <span>{online} online</span>
                      <span>•</span>
                      <span>{g.memberCount || 1} thành viên</span>
                    </div>
                  </Link>
                );
              })
            )}
          </div>
        </section>

        {/* Detail column */}
        <section>
          {loadingDetail ? (
            <div className="flex items-center justify-center rounded-2xl border border-border bg-surface py-16 text-sm text-muted">
              <Loader2 className="mr-2 h-4 w-4 animate-spin" /> Đang tải nhóm...
            </div>
          ) : !detailGroup ? (
            <div className="flex flex-col items-center justify-center rounded-2xl border border-border bg-surface py-16 text-center text-sm text-muted">
              <Users className="mb-3 h-10 w-10 opacity-30" />
              Chọn một nhóm bên trái hoặc tạo nhóm mới để quản lý thành viên &amp; phân quyền.
            </div>
          ) : (
            <div className="space-y-5">
              {/* Info card */}
              <form
                onSubmit={handleUpdateGroup}
                className="space-y-4 rounded-2xl border border-border bg-surface p-5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <h2 className="text-lg font-bold">{detailGroup.name}</h2>
                    <p className="text-xs text-muted">
                      Vai trò của bạn:{' '}
                      <span className="font-semibold text-primary">
                        {ROLE_LABELS[myRole]} ({myRole})
                      </span>
                    </p>
                  </div>
                  <div className="flex items-center gap-2">
                    {!isOwner && (
                      <button
                        type="button"
                        onClick={handleLeaveGroup}
                        className="inline-flex items-center gap-1 rounded-lg border border-warning/50 bg-amber-500/10 px-3 py-1.5 text-xs font-semibold text-amber-800 hover:bg-amber-500/20 dark:text-amber-300"
                      >
                        <LogOut className="h-3.5 w-3.5" /> Rời nhóm
                      </button>
                    )}
                    {isOwner && (
                      <button
                        type="button"
                        onClick={handleDeleteGroup}
                        className="inline-flex items-center gap-1 rounded-lg border border-danger/40 bg-danger/10 px-3 py-1.5 text-xs font-semibold text-danger hover:bg-danger/20"
                      >
                        <Trash2 className="h-3.5 w-3.5" /> Xóa nhóm
                      </button>
                    )}
                  </div>
                </div>

                <div className="grid gap-3 sm:grid-cols-2">
                  <div className="sm:col-span-2">
                    <label className="mb-1 block text-xs font-semibold text-muted">Tên nhóm</label>
                    <input
                      type="text"
                      required
                      disabled={!isOwner}
                      value={editName}
                      onChange={(e) => setEditName(e.target.value)}
                      className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                    />
                  </div>
                  <div className="sm:col-span-2">
                    <label className="mb-1 block text-xs font-semibold text-muted">Mô tả</label>
                    <textarea
                      rows={2}
                      disabled={!isOwner}
                      value={editDesc}
                      onChange={(e) => setEditDesc(e.target.value)}
                      className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary disabled:opacity-70"
                    />
                  </div>
                </div>

                {isOwner && (
                  <button
                    type="submit"
                    className="rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover"
                  >
                    Lưu thông tin nhóm
                  </button>
                )}
              </form>

              {/* Invite section */}
              {canManage && (
                <div className="space-y-3 rounded-2xl border border-border bg-surface p-5">
                  <h3 className="flex items-center gap-2 text-sm font-semibold">
                    <UserPlus className="h-4 w-4 text-primary" /> Mời thành viên mới
                  </h3>
                  <div className="flex flex-col gap-2 sm:flex-row">
                    <div className="relative flex-1">
                      <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-muted" />
                      <input
                        type="text"
                        value={inviteQuery}
                        onChange={(e) => setInviteQuery(e.target.value)}
                        placeholder="Tìm username, email hoặc họ tên..."
                        className="w-full rounded-xl border border-border bg-bg py-2 pl-9 pr-3 text-sm outline-none focus:border-primary"
                      />
                      {searchResults.length > 0 && (
                        <div className="absolute left-0 right-0 top-11 z-20 rounded-xl border border-border bg-surface p-1 shadow-xl">
                          {searchResults.map((u) => (
                            <button
                              key={u.id}
                              type="button"
                              onClick={() => handleInvite(u.username)}
                              className="flex w-full items-center justify-between rounded-lg px-3 py-2 text-left text-xs hover:bg-surface-2"
                            >
                              <span>
                                <strong>{u.fullName}</strong>{' '}
                                <span className="text-muted">@{u.username}</span>
                              </span>
                              <span className="text-primary">Mời</span>
                            </button>
                          ))}
                        </div>
                      )}
                    </div>
                    <select
                      value={inviteRole}
                      onChange={(e) => setInviteRole(e.target.value as GroupRoleCode)}
                      className="rounded-xl border border-border bg-bg px-3 py-2 text-sm outline-none focus:border-primary"
                    >
                      {isOwner && <option value="ADMIN">Phó nhóm (ADMIN)</option>}
                      <option value="EDITOR">Biên tập viên (EDITOR)</option>
                      <option value="VIEWER">Người xem (VIEWER)</option>
                    </select>
                    <button
                      type="button"
                      disabled={inviting || !inviteQuery.trim()}
                      onClick={() => handleInvite(inviteQuery)}
                      className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white transition hover:bg-primary-hover disabled:opacity-50"
                    >
                      Gửi mời
                    </button>
                  </div>

                  {pendingInvites.length > 0 && (
                    <div className="space-y-1.5 pt-2">
                      <div className="text-[11px] font-semibold uppercase tracking-wider text-muted">
                        Lời mời đang chờ ({pendingInvites.length})
                      </div>
                      {pendingInvites.map((inv) => (
                        <div
                          key={inv.id}
                          className="flex items-center justify-between rounded-lg bg-bg px-3 py-2 text-xs"
                        >
                          <span>
                            <strong>{inv.inviteeFullName || inv.inviteeUsername}</strong> •{' '}
                            {inv.intendedRole}
                          </span>
                          <button
                            type="button"
                            onClick={() => handleCancelInvite(inv.id)}
                            className="inline-flex items-center gap-1 text-danger hover:underline"
                          >
                            <X className="h-3 w-3" /> Hủy
                          </button>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}

              {/* Members list */}
              <div className="rounded-2xl border border-border bg-surface p-5">
                <h3 className="mb-3 text-sm font-semibold">
                  Thành viên ({members.length})
                </h3>
                <div className="divide-y divide-border">
                  {members.map((m) => {
                    const isOnline = onlineSet.has(Number(m.userId));
                    const isSelf = Number(m.userId) === Number(user?.id);
                    const editableRole =
                      !isSelf &&
                      (canChangeMemberRole(myRole, m.roleCode, 'EDITOR') ||
                        canChangeMemberRole(myRole, m.roleCode, 'VIEWER'));
                    const canRemove =
                      !isSelf &&
                      m.roleCode !== 'OWNER' &&
                      (isOwner || (myRole === 'ADMIN' && m.roleCode !== 'ADMIN'));

                    return (
                      <div
                        key={m.userId}
                        className="flex flex-wrap items-center justify-between gap-3 py-3"
                      >
                        <div className="flex items-center gap-3">
                          <div className="relative flex h-9 w-9 items-center justify-center rounded-full bg-primary/15 text-xs font-bold text-primary">
                            {getInitials(m.fullName || m.username)}
                            <span
                              className={`absolute bottom-0 right-0 h-2.5 w-2.5 rounded-full ring-2 ring-surface ${
                                isOnline ? 'bg-success' : 'bg-muted/40'
                              }`}
                              title={isOnline ? 'Đang trực tuyến' : 'Ngoại tuyến'}
                            />
                          </div>
                          <div>
                            <div className="text-sm font-semibold">
                              {m.fullName}
                              {isSelf && <span className="ml-1 text-xs text-muted">(Bạn)</span>}
                            </div>
                            <div className="text-xs text-muted">
                              @{m.username} • {m.email}
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center gap-2">
                          {editableRole ? (
                            <select
                              value={m.roleCode}
                              onChange={(e) =>
                                handleChangeRole(m.userId, e.target.value as GroupRoleCode)
                              }
                              className="rounded-lg border border-border bg-bg px-2.5 py-1 text-xs font-medium outline-none focus:border-primary"
                            >
                              {isOwner && <option value="ADMIN">ADMIN</option>}
                              <option value="EDITOR">EDITOR</option>
                              <option value="VIEWER">VIEWER</option>
                            </select>
                          ) : (
                            <span className="rounded-md bg-surface-2 px-2 py-1 text-xs font-semibold text-muted">
                              {m.roleCode}
                            </span>
                          )}

                          {isOwner && !isSelf && m.roleCode !== 'OWNER' && (
                            <button
                              type="button"
                              onClick={() => handleTransferOwner(m.userId, m.fullName)}
                              title="Chuyển quyền Chủ nhóm"
                              className="flex h-8 w-8 items-center justify-center rounded-lg text-amber-600 hover:bg-amber-500/10"
                            >
                              <Crown className="h-4 w-4" />
                            </button>
                          )}

                          {canRemove && (
                            <button
                              type="button"
                              onClick={() => handleRemoveMember(m.userId, m.fullName)}
                              title="Xóa khỏi nhóm"
                              className="flex h-8 w-8 items-center justify-center rounded-lg text-danger hover:bg-danger/10"
                            >
                              <Trash2 className="h-4 w-4" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
