import { describe, expect, it } from 'vitest';
import {
  canManagePoll,
  rankPollOptions,
  summarizeFinalizeRsvpPreview,
} from '../pollRanking';
import type { GroupSummary, MeetingPoll, MeetingPollOption, User } from '../../types/api';

function makeOpt(
  id: number,
  startTime: string,
  yesCount: number,
  ifNeededCount: number,
  noCount: number,
  votes: MeetingPollOption['votes'] = [],
): MeetingPollOption {
  return {
    id,
    pollId: 1,
    startTime,
    endTime: startTime,
    yesCount,
    ifNeededCount,
    noCount,
    votes,
  };
}

const makeUser = (id: number): User => ({
  id,
  username: `u${id}`,
  email: `u${id}@local`,
  fullName: `User ${id}`,
  systemRole: 'USER',
  status: 'ACTIVE',
});

const makeGroup = (role: GroupSummary['currentUserRole']): GroupSummary => ({
  id: 1,
  name: 'Group',
  createdBy: 1,
  currentUserRole: role,
});

const makePoll = (createdBy: number): MeetingPoll => ({
  id: 1,
  groupId: 1,
  createdBy,
  title: 'Sprint Sync',
  color: '#2563EB',
  durationMinutes: 60,
  status: 'OPEN',
  totalMembers: 5,
  voterCount: 0,
  currentUserVoted: false,
  options: [],
});

describe('pollRanking helpers', () => {
  it('ranks by yesCount desc, then yes+ifNeeded desc, then startTime asc', () => {
    const empty = rankPollOptions([]);
    expect(empty.bestOptionId).toBeNull();
    expect(empty.rankedIds).toEqual([]);

    const opts: MeetingPollOption[] = [
      makeOpt(1, '2026-12-29T10:00:00+07:00', 2, 1, 0),
      makeOpt(2, '2026-12-28T09:00:00+07:00', 3, 0, 1),
      makeOpt(3, '2026-12-28T15:00:00+07:00', 3, 1, 0),
      makeOpt(4, '2026-12-28T08:00:00+07:00', 3, 1, 0),
    ];

    const ranked = rankPollOptions(opts);
    // #4 and #3 both have 3 yes + 1 ifNeeded; #4 is earlier (08:00 < 15:00)
    expect(ranked.bestOptionId).toBe(4);
    expect(ranked.rankedIds).toEqual([4, 3, 2, 1]);
  });

  it('enforces canManagePoll for OWNER/ADMIN, creator EDITOR, and blocks demoted VIEWER', () => {
    const poll = makePoll(2);
    expect(canManagePoll(poll, makeUser(1), makeGroup('OWNER'))).toBe(true);
    expect(canManagePoll(poll, makeUser(1), makeGroup('ADMIN'))).toBe(true);
    expect(canManagePoll(poll, makeUser(2), makeGroup('EDITOR'))).toBe(true);
    expect(canManagePoll(poll, makeUser(3), makeGroup('EDITOR'))).toBe(false);
    expect(canManagePoll(poll, makeUser(2), makeGroup('VIEWER'))).toBe(false);
    expect(canManagePoll(poll, null, makeGroup('OWNER'))).toBe(false);
  });

  it('summarizes finalize RSVP preview counting finalizer as accepted', () => {
    const opt = makeOpt(10, '2026-12-28T09:00:00+07:00', 1, 1, 1, [
      { optionId: 10, userId: 2, voteValue: 'YES', username: 'bob', fullName: 'Bob' },
      { optionId: 10, userId: 3, voteValue: 'IF_NEEDED', username: 'carol', fullName: 'Carol' },
      { optionId: 10, userId: 4, voteValue: 'NO', username: 'dave', fullName: 'Dave' },
    ]);

    // Total 5 members: Alice(1)=finalizer unvoted->accepted, Bob(2)=YES->accepted, Carol(3)=IF_NEEDED->tentative, Dave(4)=NO->declined, Eve(5)=unvoted->pending
    expect(summarizeFinalizeRsvpPreview(opt, 5, 1)).toEqual({
      accepted: 2,
      tentative: 1,
      declined: 1,
      pending: 1,
    });
  });
});
