import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  CalendarCheck,
  Check,
  Clock,
  HelpCircle,
  ListChecks,
  Loader2,
  Lock,
  MapPin,
  Plus,
  Star,
  Trash2,
  Unlock,
  Users,
  Video,
  X,
} from 'lucide-react';
import { useAppStore } from '../store/useAppStore';
import { wsClient } from '../lib/wsClient';
import { openMeetingLinkExternal, resolveMeetingLink } from '../lib/meetingLink';
import { canCreateInGroup } from '../lib/permissions';
import { canManagePoll, rankPollOptions } from '../lib/pollRanking';
import { formatDateTimeVN, formatDateVN, formatTimeVN, formatWeekdayShortVN } from '../lib/dateUtils';
import { CreatePollModal } from '../components/polls/CreatePollModal';
import { FinalizePollModal } from '../components/polls/FinalizePollModal';
import { UserAvatar } from '../components/common/UserAvatar';
import { PageTransition } from '../components/motion/MotionPrimitives';
import type {
  ConflictCheckResponse,
  MeetingPoll,
  MeetingPollOption,
  PollVoteValue,
} from '../types/api';

interface PollsPageProps {
  onOpenEvent: (eventId: number) => void;
}

type StatusTab = 'OPEN' | 'PAST' | 'ALL';

export function PollsPage({ onOpenEvent }: PollsPageProps) {
  const user = useAppStore((s) => s.user);
  const groups = useAppStore((s) => s.groups);
  const setUnvotedOpenPollCount = useAppStore((s) => s.setUnvotedOpenPollCount);
  const pushToast = useAppStore((s) => s.pushToast);

  const groupList = useMemo(() => Array.from(groups.values()), [groups]);
  const canCreateAny = useMemo(() => groupList.some((g) => canCreateInGroup(g)), [groupList]);

  const [polls, setPolls] = useState<MeetingPoll[]>([]);
  const [loading, setLoading] = useState(true);
  const [statusTab, setStatusTab] = useState<StatusTab>('OPEN');
  const [groupFilter, setGroupFilter] = useState<string>('ALL');
  const [votingKey, setVotingKey] = useState<string | null>(null);
  const [conflictMap, setConflictMap] = useState<Record<number, number>>({});
  const failedConflictIdsRef = useRef<Set<number>>(new Set());
  const conflictResetTokenRef = useRef(0);

  const [createOpen, setCreateOpen] = useState(false);
  const [finalizeTarget, setFinalizeTarget] = useState<{
    poll: MeetingPoll;
    option: MeetingPollOption;
  } | null>(null);

  const loadPolls = useCallback(async () => {
    setLoading(true);
    try {
      const payload: Record<string, unknown> = {};
      if (groupFilter !== 'ALL') payload.groupId = Number(groupFilter);
      const resp = await wsClient.request<{ polls: MeetingPoll[]; unvotedOpenCount: number }>(
        'POLL_LIST',
        payload,
      );
      setPolls(resp.data.polls || []);
      setUnvotedOpenPollCount(Number(resp.data.unvotedOpenCount || 0));
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể tải danh sách bình chọn', 'error');
    } finally {
      setLoading(false);
    }
  }, [groupFilter, pushToast, setUnvotedOpenPollCount]);

  useEffect(() => {
    void loadPolls();
  }, [loadPolls]);

  // Live sync on POLL_CHANGED WebSocket push (debounced) & invalidate conflict cache on EVENT_CHANGED
  useEffect(() => {
    let pollTimer: number | null = null;
    const unsubPoll = wsClient.onPush('POLL_CHANGED', () => {
      if (pollTimer != null) window.clearTimeout(pollTimer);
      pollTimer = window.setTimeout(() => {
        void loadPolls();
      }, 150);
    });
    const unsubEvent = wsClient.onPush('EVENT_CHANGED', () => {
      conflictResetTokenRef.current += 1;
      failedConflictIdsRef.current.clear();
      setConflictMap({});
    });
    return () => {
      if (pollTimer != null) window.clearTimeout(pollTimer);
      unsubPoll();
      unsubEvent();
    };
  }, [loadPolls]);

  // Check current user's personal calendar conflicts for all open poll options
  useEffect(() => {
    let active = true;
    const token = conflictResetTokenRef.current;
    const openOpts: MeetingPollOption[] = [];
    for (const p of polls) {
      if (p.status === 'OPEN') {
        for (const o of p.options) {
          if (conflictMap[o.id] === undefined && !failedConflictIdsRef.current.has(o.id)) {
            openOpts.push(o);
          }
        }
      }
    }
    if (openOpts.length === 0) return;

    (async () => {
      const entries = await Promise.all(
        openOpts.map(async (opt) => {
          try {
            const resp = await wsClient.request<ConflictCheckResponse>('EVENT_CHECK_CONFLICTS', {
              groupId: null,
              startTime: opt.startTime,
              endTime: opt.endTime,
            });
            const count =
              (resp.data?.hardConflictCount || 0) + (resp.data?.tentativeConflictCount || 0);
            return [opt.id, count] as const;
          } catch {
            return [opt.id, null] as const;
          }
        }),
      );
      if (!active || token !== conflictResetTokenRef.current) return;
      let anyAdded = false;
      const updates: Record<number, number> = {};
      for (const [id, count] of entries) {
        if (count !== null) {
          updates[id] = count;
          anyAdded = true;
        } else {
          failedConflictIdsRef.current.add(id);
        }
      }
      if (anyAdded) {
        setConflictMap((prev) => ({ ...prev, ...updates }));
      }
    })();
    return () => {
      active = false;
    };
  }, [polls, conflictMap]);

  const visiblePolls = useMemo(() => {
    return polls.filter((p) => {
      if (statusTab === 'OPEN') return p.status === 'OPEN';
      if (statusTab === 'PAST') return p.status === 'CLOSED' || p.status === 'FINALIZED';
      return true;
    });
  }, [polls, statusTab]);

  const handleVote = async (
    poll: MeetingPoll,
    optionId: number,
    nextValue: PollVoteValue | null,
  ) => {
    const key = `${poll.id}:${optionId}`;
    setVotingKey(key);
    try {
      const resp = await wsClient.request<{ poll: MeetingPoll }>('POLL_VOTE', {
        pollId: poll.id,
        votes: [{ optionId, voteValue: nextValue }],
      });
      setPolls((prev) => prev.map((p) => (p.id === poll.id ? resp.data.poll : p)));
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể ghi nhận phiếu bầu', 'error');
    } finally {
      setVotingKey(null);
    }
  };

  const handleToggleClose = async (poll: MeetingPoll) => {
    const action = poll.status === 'OPEN' ? 'POLL_CLOSE' : 'POLL_REOPEN';
    try {
      const resp = await wsClient.request<{ poll: MeetingPoll }>(action, { pollId: poll.id });
      setPolls((prev) => prev.map((p) => (p.id === poll.id ? resp.data.poll : p)));
      pushToast(
        poll.status === 'OPEN' ? 'Đã đóng nhận phiếu.' : 'Đã mở lại cuộc bình chọn.',
        'success',
      );
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể cập nhật trạng thái', 'error');
    }
  };

  const handleDelete = async (poll: MeetingPoll) => {
    if (!window.confirm(`Xóa cuộc bình chọn "${poll.title}"?`)) return;
    try {
      await wsClient.request('POLL_DELETE', { pollId: poll.id });
      setPolls((prev) => prev.filter((p) => p.id !== poll.id));
      pushToast('Đã xóa cuộc bình chọn.', 'success');
    } catch (err) {
      pushToast(err instanceof Error ? err.message : 'Không thể xóa cuộc bình chọn', 'error');
    }
  };

  return (
    <div className="ta-mesh-subtle flex-1 overflow-y-auto p-4 sm:p-6">
      <PageTransition className="mx-auto max-w-5xl space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="flex items-center gap-2 text-xl font-bold tracking-tight text-fg">
              <ListChecks className="h-5 w-5 text-primary" />
              Bình chọn giờ họp
            </h1>
            <p className="mt-0.5 text-sm text-muted">
              Biểu quyết công khai 3 mức theo thời gian thực và chốt thành sự kiện nhóm trong 1 chạm.
            </p>
          </div>
          {canCreateAny && (
            <button
              type="button"
              onClick={() => setCreateOpen(true)}
              className="ta-btn-primary inline-flex items-center gap-1.5 rounded-xl px-4 py-2 text-sm font-semibold"
            >
              <Plus className="h-4 w-4" />
              Tạo bình chọn giờ
            </button>
          )}
        </div>

        {/* Filter bar */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center rounded-xl border border-border bg-surface p-1">
            {(
              [
                { key: 'OPEN', label: 'Đang mở' },
                { key: 'PAST', label: 'Đã đóng / Đã chốt' },
                { key: 'ALL', label: 'Tất cả' },
              ] as const
            ).map((t) => (
              <button
                key={t.key}
                type="button"
                onClick={() => setStatusTab(t.key)}
                className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  statusTab === t.key ? 'bg-primary text-white' : 'text-muted hover:text-fg'
                }`}
              >
                {t.label}
              </button>
            ))}
          </div>

          <select
            value={groupFilter}
            onChange={(e) => setGroupFilter(e.target.value)}
            className="rounded-xl border border-border bg-surface px-3 py-2 text-xs font-medium text-fg outline-none focus:border-primary"
          >
            <option value="ALL">Tất cả nhóm</option>
            {groupList.map((g) => (
              <option key={g.id} value={g.id}>
                Nhóm: {g.name}
              </option>
            ))}
          </select>
        </div>

        {loading && polls.length === 0 ? (
          <div className="flex items-center justify-center py-16 text-sm text-muted">
            <Loader2 className="mr-2 h-4 w-4 animate-spin text-primary" />
            Đang tải các cuộc bình chọn...
          </div>
        ) : visiblePolls.length === 0 ? (
          <div className="rounded-2xl border border-dashed border-border bg-surface/50 py-14 text-center">
            <ListChecks className="mx-auto mb-2 h-8 w-8 text-muted/60" />
            <div className="text-sm font-medium text-fg">Chưa có cuộc bình chọn nào ở mục này</div>
            {canCreateAny && (
              <button
                type="button"
                onClick={() => setCreateOpen(true)}
                className="mt-3 inline-flex items-center gap-1.5 rounded-lg bg-primary/10 px-3 py-1.5 text-xs font-semibold text-primary hover:bg-primary/20"
              >
                <Plus className="h-3.5 w-3.5" /> Tạo bình chọn đầu tiên
              </button>
            )}
          </div>
        ) : (
          <div className="space-y-4">
            {visiblePolls.map((poll) => {
              const group = groups.get(Number(poll.groupId));
              const canManage = canManagePoll(poll, user, group);
              const { bestOptionId } = rankPollOptions(poll.options);
              const isOpen = poll.status === 'OPEN';

              return (
                <article
                  key={poll.id}
                  className="ta-card-elevated overflow-hidden rounded-2xl"
                >
                  {/* Poll header */}
                  <div className="border-b border-border px-5 py-4">
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div className="min-w-0 flex-1 space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span
                            className="h-2.5 w-2.5 rounded-full"
                            style={{ backgroundColor: poll.color || '#2563EB' }}
                          />
                          <h2 className="text-base font-bold text-fg">{poll.title}</h2>
                          <span
                            className={`rounded-full px-2 py-0.5 text-[10px] font-bold uppercase ${
                              poll.status === 'OPEN'
                                ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                                : poll.status === 'CLOSED'
                                  ? 'bg-amber-500/15 text-amber-800 dark:text-amber-300'
                                  : 'bg-primary/15 text-primary'
                            }`}
                          >
                            {poll.status === 'OPEN'
                              ? 'Đang mở'
                              : poll.status === 'CLOSED'
                                ? 'Đã đóng'
                                : 'Đã chốt lịch'}
                          </span>
                          {isOpen && !poll.currentUserVoted && (
                            <span className="rounded-full bg-rose-500/15 px-2 py-0.5 text-[10px] font-semibold text-rose-700 dark:text-rose-300">
                              Bạn chưa bình chọn
                            </span>
                          )}
                        </div>
                        {poll.description && (
                          <p className="text-xs text-muted">{poll.description}</p>
                        )}
                        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 pt-1 text-[11px] text-muted">
                          <span className="inline-flex items-center gap-1 font-medium text-fg/80">
                            <Users className="h-3.5 w-3.5 text-primary" />
                            {poll.groupName} ({poll.voterCount}/{poll.totalMembers} đã bầu)
                          </span>
                          <span className="inline-flex items-center gap-1">
                            <Clock className="h-3.5 w-3.5" /> {poll.durationMinutes} phút
                          </span>
                          {poll.location && (
                            <span className="inline-flex items-center gap-1">
                              <MapPin className="h-3.5 w-3.5" /> {poll.location}
                            </span>
                          )}
                          {(() => {
                            const link = resolveMeetingLink(poll.meetingUrl, poll.location);
                            return link ? (
                              <button
                                type="button"
                                onClick={() => openMeetingLinkExternal(link.url)}
                                className="inline-flex items-center gap-1 rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-semibold text-primary transition hover:bg-primary hover:text-white"
                              >
                                <Video className="h-3 w-3" /> {link.label}
                              </button>
                            ) : null;
                          })()}
                          {poll.deadlineAt && poll.status !== 'FINALIZED' && (
                            <span className="font-medium text-amber-700 dark:text-amber-300">
                              Hạn chót: {formatDateTimeVN(poll.deadlineAt)}
                            </span>
                          )}
                          <span>Tạo bởi {poll.creatorFullName || poll.creatorUsername}</span>
                        </div>
                      </div>

                      <div className="flex flex-wrap items-center gap-2">
                        {poll.status === 'FINALIZED' && poll.finalizedEventId && (
                          <button
                            type="button"
                            onClick={() => onOpenEvent(Number(poll.finalizedEventId))}
                            className="inline-flex items-center gap-1.5 rounded-lg bg-primary/10 px-3 py-1.5 text-xs font-semibold text-primary transition hover:bg-primary hover:text-white"
                          >
                            <CalendarCheck className="h-3.5 w-3.5" />
                            Xem sự kiện đã chốt
                          </button>
                        )}
                        {canManage && poll.status !== 'FINALIZED' && (
                          <button
                            type="button"
                            onClick={() => handleToggleClose(poll)}
                            className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs font-medium text-fg transition hover:bg-surface-2"
                          >
                            {poll.status === 'OPEN' ? (
                              <>
                                <Lock className="h-3.5 w-3.5" /> Đóng phiếu
                              </>
                            ) : (
                              <>
                                <Unlock className="h-3.5 w-3.5" /> Mở lại
                              </>
                            )}
                          </button>
                        )}
                        {canManage && (
                          <button
                            type="button"
                            onClick={() => handleDelete(poll)}
                            className="flex h-8 w-8 items-center justify-center rounded-lg border border-border text-muted transition hover:border-danger/40 hover:bg-danger/10 hover:text-danger"
                            title="Xóa cuộc bình chọn"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    </div>
                  </div>

                  {/* Doodle Matrix Options */}
                  <div className="divide-y divide-border/70">
                    {poll.options.map((opt) => {
                      const isBest =
                        poll.options.length > 0 &&
                        opt.id === bestOptionId &&
                        opt.yesCount + opt.ifNeededCount > 0;
                      const isChosen =
                        poll.status === 'FINALIZED' && poll.finalizedOptionId === opt.id;
                      const myVote = opt.votes.find(
                        (v) => user && Number(v.userId) === Number(user.id),
                      )?.voteValue;
                      const conflicts = conflictMap[opt.id];
                      const yesVoters = opt.votes.filter((v) => v.voteValue === 'YES');
                      const maybeVoters = opt.votes.filter((v) => v.voteValue === 'IF_NEEDED');
                      const noVoters = opt.votes.filter((v) => v.voteValue === 'NO');
                      const isEnded = new Date(opt.endTime).getTime() <= Date.now();
                      const busy = votingKey === `${poll.id}:${opt.id}`;

                      return (
                        <div
                          key={opt.id}
                          className={`px-5 py-3.5 transition ${
                            isChosen
                              ? 'bg-primary/8'
                              : isBest && poll.status !== 'FINALIZED'
                                ? 'bg-emerald-500/5'
                                : ''
                          }`}
                        >
                          <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
                            {/* Slot info */}
                            <div className="min-w-0 flex-1 space-y-1">
                              <div className="flex flex-wrap items-center gap-2">
                                <span className="text-sm font-semibold text-fg">
                                  {formatWeekdayShortVN(new Date(opt.startTime))},{' '}
                                  {formatDateVN(opt.startTime)} • {formatTimeVN(opt.startTime)} –{' '}
                                  {formatTimeVN(opt.endTime)}
                                </span>
                                {isChosen && (
                                  <span className="inline-flex items-center gap-1 rounded-full bg-primary px-2 py-0.5 text-[10px] font-bold text-white">
                                    <CalendarCheck className="h-3 w-3" /> Đã chốt
                                  </span>
                                )}
                                {!isChosen && isBest && (
                                  <span className="inline-flex items-center gap-1 rounded-full bg-amber-500/15 px-2 py-0.5 text-[10px] font-bold text-amber-800 dark:text-amber-300">
                                    <Star className="h-3 w-3 fill-current" /> Khung giờ tối ưu nhất
                                  </span>
                                )}
                                {isOpen && conflicts !== undefined && (
                                  <span
                                    className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-medium ${
                                      conflicts > 0
                                        ? 'bg-rose-500/15 text-rose-700 dark:text-rose-300'
                                        : 'bg-emerald-500/12 text-emerald-700 dark:text-emerald-300'
                                    }`}
                                  >
                                    {conflicts > 0 ? (
                                      <>
                                        <AlertTriangle className="h-3 w-3" /> Trùng {conflicts} lịch
                                        của bạn
                                      </>
                                    ) : (
                                      <>
                                        <Check className="h-3 w-3" /> Lịch của bạn trống
                                      </>
                                    )}
                                  </span>
                                )}
                              </div>

                              {/* Public voters breakdown */}
                              <div className="flex flex-wrap gap-x-4 gap-y-1.5 text-[11px]">
                                <div className="flex flex-wrap items-center gap-1 text-emerald-700 dark:text-emerald-300">
                                  <strong>✓ Rảnh ({opt.yesCount})</strong>
                                  {yesVoters.map((v) => (
                                    <span
                                      key={v.userId}
                                      title={v.fullName}
                                      className="inline-flex items-center gap-1 rounded-full bg-emerald-500/10 py-0.5 pl-0.5 pr-2"
                                    >
                                      <UserAvatar userId={v.userId} avatarUrl={v.avatarUrl} name={v.fullName || v.username} size="xs" />
                                      <span>{v.fullName}</span>
                                    </span>
                                  ))}
                                </div>
                                <div className="flex flex-wrap items-center gap-1 text-amber-800 dark:text-amber-300">
                                  <strong>? Có thể ({opt.ifNeededCount})</strong>
                                  {maybeVoters.map((v) => (
                                    <span
                                      key={v.userId}
                                      title={v.fullName}
                                      className="inline-flex items-center gap-1 rounded-full bg-amber-500/10 py-0.5 pl-0.5 pr-2"
                                    >
                                      <UserAvatar userId={v.userId} avatarUrl={v.avatarUrl} name={v.fullName || v.username} size="xs" />
                                      <span>{v.fullName}</span>
                                    </span>
                                  ))}
                                </div>
                                <div className="flex flex-wrap items-center gap-1 text-rose-700 dark:text-rose-300">
                                  <strong>✕ Bận ({opt.noCount})</strong>
                                  {noVoters.map((v) => (
                                    <span
                                      key={v.userId}
                                      title={v.fullName}
                                      className="inline-flex items-center gap-1 rounded-full bg-rose-500/10 py-0.5 pl-0.5 pr-2"
                                    >
                                      <UserAvatar userId={v.userId} avatarUrl={v.avatarUrl} name={v.fullName || v.username} size="xs" />
                                      <span>{v.fullName}</span>
                                    </span>
                                  ))}
                                </div>
                              </div>
                            </div>

                            {/* Vote controls & Finalize button */}
                            <div className="flex flex-wrap items-center gap-2">
                              {isOpen && (
                                <div className="flex items-center gap-1 rounded-xl border border-border bg-bg p-1">
                                  {(
                                    [
                                      {
                                        value: 'YES',
                                        label: 'Rảnh',
                                        icon: Check,
                                        activeCls: 'bg-emerald-600 text-white',
                                      },
                                      {
                                        value: 'IF_NEEDED',
                                        label: 'Có thể',
                                        icon: HelpCircle,
                                        activeCls: 'bg-amber-500 text-white',
                                      },
                                      {
                                        value: 'NO',
                                        label: 'Bận',
                                        icon: X,
                                        activeCls: 'bg-rose-600 text-white',
                                      },
                                    ] as const
                                  ).map(({ value, label, icon: Icon, activeCls }) => {
                                    const active = myVote === value;
                                    return (
                                      <button
                                        key={value}
                                        type="button"
                                        disabled={busy}
                                        onClick={() =>
                                          handleVote(poll, opt.id, active ? null : value)
                                        }
                                        className={`inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-xs font-semibold transition disabled:opacity-60 ${
                                          active
                                            ? activeCls
                                            : 'text-muted hover:bg-surface-2 hover:text-fg'
                                        }`}
                                      >
                                        <Icon className="h-3.5 w-3.5" />
                                        {label}
                                      </button>
                                    );
                                  })}
                                </div>
                              )}

                              {canManage && poll.status !== 'FINALIZED' && (
                                <button
                                  type="button"
                                  disabled={isEnded}
                                  title={
                                    isEnded
                                      ? 'Khung giờ này đã kết thúc ở quá khứ'
                                      : 'Chốt khung giờ này thành sự kiện chính thức'
                                  }
                                  onClick={() => setFinalizeTarget({ poll, option: opt })}
                                  className="inline-flex items-center gap-1 rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-45"
                                >
                                  <CalendarCheck className="h-3.5 w-3.5" />
                                  Chốt khung giờ này
                                </button>
                              )}
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </article>
              );
            })}
          </div>
        )}
      </PageTransition>

      <CreatePollModal
        open={createOpen}
        defaultGroupId={groupFilter !== 'ALL' ? Number(groupFilter) : null}
        onClose={() => setCreateOpen(false)}
        onCreated={(created) => {
          setPolls((prev) => (prev.some((p) => p.id === created.id) ? prev : [created, ...prev]));
        }}
      />

      <FinalizePollModal
        poll={finalizeTarget?.poll ?? null}
        option={finalizeTarget?.option ?? null}
        onClose={() => setFinalizeTarget(null)}
        onFinalized={(updatedPoll, ev) => {
          setPolls((prev) => prev.map((p) => (p.id === updatedPoll.id ? updatedPoll : p)));
          pushToast(`Sự kiện "${ev.title}" đã được thêm vào lịch nhóm.`, 'info');
        }}
      />
    </div>
  );
}
