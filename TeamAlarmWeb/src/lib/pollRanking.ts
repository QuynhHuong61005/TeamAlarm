import type {
  GroupSummary,
  MeetingPoll,
  MeetingPollOption,
  User,
} from '../types/api';

export interface PollRankingResult {
  bestOptionId: number | null;
  rankedIds: number[];
}

/**
 * Xếp hạng khung giờ ứng viên của cuộc bình chọn:
 * 1. Nhiều phiếu YES nhất
 * 2. Tổng (YES + IF_NEEDED) cao nhất
 * 3. Thời gian bắt đầu sớm hơn
 */
export function rankPollOptions(options: MeetingPollOption[]): PollRankingResult {
  if (!Array.isArray(options) || options.length === 0) {
    return { bestOptionId: null, rankedIds: [] };
  }
  const sorted = [...options].sort((a, b) => {
    if (b.yesCount !== a.yesCount) return b.yesCount - a.yesCount;
    const scoreA = a.yesCount + a.ifNeededCount;
    const scoreB = b.yesCount + b.ifNeededCount;
    if (scoreB !== scoreA) return scoreB - scoreA;
    return new Date(a.startTime).getTime() - new Date(b.startTime).getTime();
  });
  return {
    bestOptionId: sorted[0]?.id ?? null,
    rankedIds: sorted.map((o) => o.id),
  };
}

/**
 * Kiểm tra quyền quản lý Poll (Đóng / Mở lại / Chốt / Xóa):
 * OWNER/ADMIN của nhóm, hoặc người tạo Poll nếu vẫn còn quyền tạo lịch (EDITOR trở lên).
 */
export function canManagePoll(
  poll: MeetingPoll,
  user: User | null,
  group?: GroupSummary,
): boolean {
  if (!user || !group) return false;
  if (group.currentUserRole === 'OWNER' || group.currentUserRole === 'ADMIN') {
    return true;
  }
  if (group.currentUserRole === 'EDITOR' && Number(poll.createdBy) === Number(user.id)) {
    return true;
  }
  return false;
}

export interface FinalizeRsvpPreview {
  accepted: number;
  tentative: number;
  declined: number;
  pending: number;
}

/**
 * Tính trước số lượng từng trạng thái RSVP khi chốt khung giờ thành sự kiện chính thức
 * (người bấm chốt luôn được gán ACCEPTED dù chưa vote ở khung giờ đó).
 */
export function summarizeFinalizeRsvpPreview(
  option: MeetingPollOption,
  totalMembers: number,
  finalizerUserId: number,
): FinalizeRsvpPreview {
  let accepted = 0;
  let tentative = 0;
  let declined = 0;
  let finalizerCounted = false;

  for (const v of option.votes || []) {
    if (Number(v.userId) === Number(finalizerUserId)) {
      accepted += 1;
      finalizerCounted = true;
      continue;
    }
    if (v.voteValue === 'YES') accepted += 1;
    else if (v.voteValue === 'IF_NEEDED') tentative += 1;
    else if (v.voteValue === 'NO') declined += 1;
  }

  if (!finalizerCounted && totalMembers > 0) {
    accepted += 1;
  }

  const accounted = accepted + tentative + declined;
  const pending = Math.max(0, totalMembers - accounted);
  return { accepted, tentative, declined, pending };
}
