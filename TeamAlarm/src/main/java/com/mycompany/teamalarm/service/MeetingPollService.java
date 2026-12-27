package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.EventReminderDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.MeetingPollDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.MeetingPoll;
import com.mycompany.teamalarm.model.MeetingPollOption;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.PollStatus;
import com.mycompany.teamalarm.model.PollVoteValue;
import com.mycompany.teamalarm.model.ReminderChannel;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nghiệp vụ Bình chọn chốt giờ họp nhóm (Meeting Poll kiểu Doodle):
 * - Phân quyền RBAC chặt chẽ (VIEWER được vote, EDITOR+ được tạo, creator/OWNER/ADMIN được đóng/mở/chốt/xóa).
 * - Kiểm tra chống trùng khung giờ, chống injection optionId chéo poll, chống chốt giờ quá khứ hoặc chốt 2 lần.
 * - Giao dịch chốt Poll -> Sự kiện nhóm nguyên tử kèm map 4 trạng thái RSVP và tự hủy mốc nhắc quá khứ.
 */
public class MeetingPollService {

    private static final int MIN_OPTIONS = 2;
    private static final int MAX_OPTIONS = 20;
    private static final List<EventReminderDao.ReminderSlot> DEFAULT_REMINDERS =
            List.of(new EventReminderDao.ReminderSlot(15, ReminderChannel.WEBSOCKET));

    public record TimeSlotInput(OffsetDateTime startTime, OffsetDateTime endTime) {
    }

    public record CreatePollRequest(
            Long groupId,
            String title,
            String description,
            String location,
            String color,
            int durationMinutes,
            OffsetDateTime deadlineAt,
            List<TimeSlotInput> options,
            String meetingUrl) {
        public CreatePollRequest(
                Long groupId,
                String title,
                String description,
                String location,
                String color,
                int durationMinutes,
                OffsetDateTime deadlineAt,
                List<TimeSlotInput> options) {
            this(groupId, title, description, location, color, durationMinutes, deadlineAt, options, null);
        }
    }

    public record VoteEntry(Long optionId, PollVoteValue voteValue) {
    }

    public record FinalizePollRequest(
            Long pollId,
            Long optionId,
            String title,
            String description,
            String location,
            String color,
            List<EventReminderDao.ReminderSlot> reminders,
            String meetingUrl) {
        public FinalizePollRequest(
                Long pollId,
                Long optionId,
                String title,
                String description,
                String location,
                String color,
                List<EventReminderDao.ReminderSlot> reminders) {
            this(pollId, optionId, title, description, location, color, reminders, null);
        }
    }

    public record PollListResult(List<MeetingPoll> polls, int unvotedOpenCount) {
    }

    public record FinalizePollResult(MeetingPoll poll, Event event) {
    }

    private final DatabaseManager db;
    private final MeetingPollDao pollDao;
    private final EventDao eventDao;
    private final EventParticipantDao participantDao;
    private final EventReminderDao reminderDao;
    private final GroupDao groupDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;

    public MeetingPollService(
            DatabaseManager db,
            MeetingPollDao pollDao,
            EventDao eventDao,
            EventParticipantDao participantDao,
            EventReminderDao reminderDao,
            GroupDao groupDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher) {
        this.db = db;
        this.pollDao = pollDao;
        this.eventDao = eventDao;
        this.participantDao = participantDao;
        this.reminderDao = reminderDao;
        this.groupDao = groupDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
    }

    public PollListResult listPolls(Long actorId, Long groupId, PollStatus status) {
        try (Connection conn = db.getConnection()) {
            if (groupId != null) {
                permissionGuard.requireGroupMember(conn, groupId, actorId);
            }
            List<MeetingPoll> polls = pollDao.findPollsForUser(conn, actorId, groupId, status);
            int unvotedOpen = pollDao.countUnvotedOpenPolls(conn, actorId);
            return new PollListResult(polls, unvotedOpen);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải danh sách bình chọn", e);
        }
    }

    public MeetingPoll getPollDetail(Long actorId, Long pollId) {
        if (pollId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã cuộc bình chọn (pollId)");
        }
        try (Connection conn = db.getConnection()) {
            MeetingPoll poll = pollDao.findById(conn, pollId, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy cuộc bình chọn"));
            permissionGuard.requireGroupMember(conn, poll.getGroupId(), actorId);
            return poll;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải chi tiết bình chọn", e);
        }
    }

    public int countUnvotedOpenPolls(Long userId) {
        if (userId == null) {
            return 0;
        }
        try (Connection conn = db.getConnection()) {
            return pollDao.countUnvotedOpenPolls(conn, userId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi đếm cuộc bình chọn chưa bỏ phiếu", e);
        }
    }

    public MeetingPoll createPoll(Long actorId, CreatePollRequest req) {
        if (req.groupId() == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Cuộc bình chọn phải thuộc về một nhóm");
        }
        String cleanTitle = trimToNull(req.title());
        if (cleanTitle == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề cuộc bình chọn không được để trống");
        }
        if (cleanTitle.length() > 150) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề cuộc bình chọn không được vượt quá 150 ký tự");
        }
        String cleanLocation = trimToNull(req.location());
        if (cleanLocation != null && cleanLocation.length() > 150) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Địa điểm không được vượt quá 150 ký tự");
        }
        String cleanMeetingUrl = com.mycompany.teamalarm.util.MeetingUrlValidator.normalizeAndValidate(req.meetingUrl());
        if (req.durationMinutes() < 15 || req.durationMinutes() > 1440) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thời lượng cuộc họp phải từ 15 đến 1440 phút");
        }
        if (req.deadlineAt() != null && !req.deadlineAt().isAfter(OffsetDateTime.now())) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Hạn chót bỏ phiếu phải nằm ở tương lai");
        }
        if (req.options() == null || req.options().size() < MIN_OPTIONS || req.options().size() > MAX_OPTIONS) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Cần chọn từ " + MIN_OPTIONS + " đến " + MAX_OPTIONS + " khung giờ ứng viên");
        }
        Set<String> seenSlots = new HashSet<>();
        List<MeetingPollOption> optionModels = new ArrayList<>(req.options().size());
        for (TimeSlotInput slot : req.options()) {
            if (slot == null || slot.startTime() == null || slot.endTime() == null) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khung giờ ứng viên không được để trống");
            }
            if (!slot.endTime().isAfter(slot.startTime())) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Giờ kết thúc khung giờ phải lớn hơn giờ bắt đầu");
            }
            String key = slot.startTime().toInstant().toEpochMilli() + ":" + slot.endTime().toInstant().toEpochMilli();
            if (!seenSlots.add(key)) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không được có khung giờ ứng viên bị trùng lặp");
            }
            MeetingPollOption opt = new MeetingPollOption();
            opt.setStartTime(slot.startTime());
            opt.setEndTime(slot.endTime());
            optionModels.add(opt);
        }

        try {
            record Outcome(MeetingPoll poll, List<Notification> notifications, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                GroupMember actorMember = permissionGuard.requireGroupMember(conn, req.groupId(), actorId);
                permissionGuard.requireCanCreateGroupEvent(actorMember);

                MeetingPoll poll = new MeetingPoll();
                poll.setGroupId(req.groupId());
                poll.setCreatedBy(actorId);
                poll.setTitle(cleanTitle);
                poll.setDescription(trimToNull(req.description()));
                poll.setLocation(cleanLocation);
                poll.setMeetingUrl(cleanMeetingUrl);
                poll.setColor(trimToNull(req.color()) != null ? req.color().trim() : "#2563EB");
                poll.setDurationMinutes(req.durationMinutes());
                poll.setDeadlineAt(req.deadlineAt());
                poll.setStatus(PollStatus.OPEN);

                pollDao.insertPoll(conn, poll);
                pollDao.insertOptions(conn, poll.getId(), optionModels);
                MeetingPoll hydrated = pollDao.findById(conn, poll.getId(), actorId).orElseThrow();

                List<GroupMember> members = groupDao.findMembers(conn, req.groupId());
                Set<Long> memberIds = new LinkedHashSet<>();
                List<Notification> toInsert = new ArrayList<>();
                for (GroupMember m : members) {
                    memberIds.add(m.getUserId());
                    if (!m.getUserId().equals(actorId)) {
                        String msg = String.format("Nhóm \"%s\" có cuộc bình chọn giờ họp mới: \"%s\".",
                                hydrated.getGroupName(), hydrated.getTitle());
                        toInsert.add(new Notification(
                                m.getUserId(), null, null, NotificationType.POLL_CREATED,
                                "Bình chọn giờ họp mới", msg));
                    }
                }
                List<Notification> savedNotifs = toInsert.isEmpty()
                        ? List.of()
                        : notificationDao.insertBatch(conn, toInsert);
                return new Outcome(hydrated, savedNotifs, memberIds);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onPollChanged(
                    "CREATED", outcome.poll(), outcome.poll().getId(), outcome.poll().getGroupId(), outcome.memberIds());
            return outcome.poll();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo cuộc bình chọn", e);
        }
    }

    public MeetingPoll castVotes(Long actorId, Long pollId, List<VoteEntry> votes) {
        if (pollId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã cuộc bình chọn (pollId)");
        }
        if (votes == null || votes.isEmpty()) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Cần gửi ít nhất một lựa chọn bỏ phiếu");
        }
        try {
            record Outcome(MeetingPoll poll, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                MeetingPoll locked = pollDao.findByIdForUpdate(conn, pollId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy cuộc bình chọn"));
                permissionGuard.requireGroupMember(conn, locked.getGroupId(), actorId);

                if (locked.getStatus() != PollStatus.OPEN) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Cuộc bình chọn đã đóng hoặc đã chốt lịch");
                }
                if (locked.getDeadlineAt() != null && !locked.getDeadlineAt().isAfter(OffsetDateTime.now())) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Cuộc bình chọn đã hết hạn bỏ phiếu");
                }

                Set<Long> validOptionIds = pollDao.findOptionIdsForPoll(conn, pollId);
                for (VoteEntry entry : votes) {
                    if (entry == null || entry.optionId() == null || !validOptionIds.contains(entry.optionId())) {
                        throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Khung giờ bỏ phiếu không thuộc cuộc bình chọn này");
                    }
                }
                for (VoteEntry entry : votes) {
                    if (entry.voteValue() == null) {
                        pollDao.deleteVote(conn, entry.optionId(), actorId);
                    } else {
                        pollDao.upsertVote(conn, entry.optionId(), actorId, entry.voteValue());
                    }
                }
                MeetingPoll hydrated = pollDao.findById(conn, pollId, actorId).orElseThrow();
                return new Outcome(hydrated, collectMemberIds(conn, locked.getGroupId()));
            });

            realtimePublisher.onPollChanged(
                    "VOTED", outcome.poll(), pollId, outcome.poll().getGroupId(), outcome.memberIds());
            return outcome.poll();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi ghi nhận phiếu bầu", e);
        }
    }

    public MeetingPoll closePoll(Long actorId, Long pollId) {
        return transitionPollStatus(actorId, pollId, PollStatus.CLOSED, "CLOSED", false);
    }

    public MeetingPoll reopenPoll(Long actorId, Long pollId) {
        return transitionPollStatus(actorId, pollId, PollStatus.OPEN, "REOPENED", true);
    }

    private MeetingPoll transitionPollStatus(
            Long actorId, Long pollId, PollStatus targetStatus, String changeType, boolean clearExpiredDeadline) {
        if (pollId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã cuộc bình chọn (pollId)");
        }
        try {
            record Outcome(MeetingPoll poll, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                MeetingPoll locked = pollDao.findByIdForUpdate(conn, pollId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy cuộc bình chọn"));
                requireCanManagePoll(conn, locked, actorId);
                if (locked.getStatus() == PollStatus.FINALIZED) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT,
                            "Cuộc bình chọn đã chốt thành sự kiện chính thức, không thể thay đổi trạng thái");
                }
                pollDao.updateStatus(conn, pollId, targetStatus, clearExpiredDeadline);
                MeetingPoll hydrated = pollDao.findById(conn, pollId, actorId).orElseThrow();
                return new Outcome(hydrated, collectMemberIds(conn, locked.getGroupId()));
            });
            realtimePublisher.onPollChanged(
                    changeType, outcome.poll(), pollId, outcome.poll().getGroupId(), outcome.memberIds());
            return outcome.poll();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi cập nhật trạng thái bình chọn", e);
        }
    }

    public void deletePoll(Long actorId, Long pollId) {
        if (pollId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã cuộc bình chọn (pollId)");
        }
        try {
            record Outcome(Long groupId, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                MeetingPoll locked = pollDao.findByIdForUpdate(conn, pollId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy cuộc bình chọn"));
                requireCanManagePoll(conn, locked, actorId);
                Set<Long> memberIds = collectMemberIds(conn, locked.getGroupId());
                pollDao.deletePoll(conn, pollId);
                return new Outcome(locked.getGroupId(), memberIds);
            });
            realtimePublisher.onPollChanged("DELETED", null, pollId, outcome.groupId(), outcome.memberIds());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa cuộc bình chọn", e);
        }
    }

    public FinalizePollResult finalizePoll(Long actorId, FinalizePollRequest req) {
        if (req.pollId() == null || req.optionId() == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã cuộc bình chọn hoặc khung giờ cần chốt");
        }
        List<EventReminderDao.ReminderSlot> effectiveReminders =
                (req.reminders() == null) ? DEFAULT_REMINDERS : req.reminders();
        for (EventReminderDao.ReminderSlot r : effectiveReminders) {
            if (r == null || r.remindBeforeMinutes() < 0) {
                throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Số phút nhắc trước phải lớn hơn hoặc bằng 0");
            }
        }

        try {
            record Outcome(MeetingPoll poll, Event event, List<Notification> notifications, Set<Long> memberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                MeetingPoll locked = pollDao.findByIdForUpdate(conn, req.pollId())
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy cuộc bình chọn"));
                requireCanManagePoll(conn, locked, actorId);
                if (locked.getStatus() == PollStatus.FINALIZED) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT,
                            "Cuộc bình chọn này đã được chốt thành sự kiện trước đó");
                }

                MeetingPollOption chosen = pollDao.findOptionByIdAndPollId(conn, req.optionId(), req.pollId())
                        .orElseThrow(() -> new ServiceException(ErrorCode.VALIDATION_ERROR,
                                "Khung giờ cần chốt không thuộc cuộc bình chọn này"));
                if (!chosen.getEndTime().isAfter(OffsetDateTime.now())) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                            "Không thể chốt khung giờ đã kết thúc ở quá khứ");
                }

                String title = trimToNull(req.title()) != null ? req.title().trim() : locked.getTitle();
                String description = req.description() != null ? trimToNull(req.description()) : locked.getDescription();
                String location = req.location() != null ? trimToNull(req.location()) : locked.getLocation();
                String meetingUrl = com.mycompany.teamalarm.util.MeetingUrlValidator.resolveUpdatedUrl(
                        req.meetingUrl(), locked.getMeetingUrl());
                if (title != null && title.length() > 150) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tiêu đề sự kiện không được vượt quá 150 ký tự");
                }
                if (location != null && location.length() > 150) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Địa điểm không được vượt quá 150 ký tự");
                }
                String color = trimToNull(req.color()) != null ? req.color().trim() : locked.getColor();

                Event event = new Event();
                event.setGroupId(locked.getGroupId());
                event.setCreatedBy(actorId);
                event.setTitle(title);
                event.setDescription(description);
                event.setLocation(location);
                event.setMeetingUrl(meetingUrl);
                event.setColor(color != null ? color : "#2563EB");
                event.setStartTime(chosen.getStartTime());
                event.setEndTime(chosen.getEndTime());
                event.setStatus(EventStatus.SCHEDULED);
                Event createdEvent = eventDao.insert(conn, event);

                // Chuyển đổi phiếu bầu -> 4 trạng thái RSVP trong cùng Transaction
                List<GroupMember> members = groupDao.findMembers(conn, locked.getGroupId());
                Map<Long, PollVoteValue> votesByUser = pollDao.findVotesByOptionId(conn, chosen.getId());
                Set<Long> memberIds = new LinkedHashSet<>();
                List<Notification> toInsert = new ArrayList<>();
                for (GroupMember m : members) {
                    Long uid = m.getUserId();
                    memberIds.add(uid);
                    RsvpStatus rsvp;
                    if (uid.equals(actorId)) {
                        rsvp = RsvpStatus.ACCEPTED;
                    } else {
                        PollVoteValue v = votesByUser.get(uid);
                        if (v == PollVoteValue.YES) rsvp = RsvpStatus.ACCEPTED;
                        else if (v == PollVoteValue.IF_NEEDED) rsvp = RsvpStatus.TENTATIVE;
                        else if (v == PollVoteValue.NO) rsvp = RsvpStatus.DECLINED;
                        else rsvp = RsvpStatus.PENDING;
                    }
                    participantDao.upsertParticipant(conn, createdEvent.getId(), uid, rsvp);

                    if (!uid.equals(actorId)) {
                        String msg = String.format("Cuộc bình chọn \"%s\" đã được chốt thành lịch chính thức trong nhóm.",
                                title);
                        toInsert.add(new Notification(
                                uid, createdEvent.getId(), null, NotificationType.POLL_FINALIZED,
                                "Đã chốt lịch họp từ bình chọn", msg));
                    }
                }

                // Tự hủy các mốc nhắc đã qua nếu chốt sát giờ
                reminderDao.replaceRemindersForEvent(
                        conn, createdEvent.getId(), createdEvent.getStartTime(), effectiveReminders, true);
                pollDao.markFinalized(conn, locked.getId(), chosen.getId(), createdEvent.getId(), actorId);

                createdEvent.setParticipants(participantDao.findByEventId(conn, createdEvent.getId()));
                createdEvent.setReminders(reminderDao.findByEventId(conn, createdEvent.getId()));
                MeetingPoll hydratedPoll = pollDao.findById(conn, locked.getId(), actorId).orElseThrow();
                List<Notification> savedNotifs = toInsert.isEmpty()
                        ? List.of()
                        : notificationDao.insertBatch(conn, toInsert);
                return new Outcome(hydratedPoll, createdEvent, savedNotifs, memberIds);
            });

            if (!outcome.notifications().isEmpty()) {
                realtimePublisher.onNotificationsCreated(outcome.notifications());
            }
            realtimePublisher.onEventChanged("CREATED", outcome.event(), outcome.memberIds());
            realtimePublisher.onPollChanged(
                    "FINALIZED", outcome.poll(), outcome.poll().getId(), outcome.poll().getGroupId(), outcome.memberIds());
            return new FinalizePollResult(outcome.poll(), outcome.event());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi chốt cuộc bình chọn", e);
        }
    }

    private void requireCanManagePoll(Connection conn, MeetingPoll poll, Long actorId) throws SQLException {
        GroupMember member = permissionGuard.requireGroupMember(conn, poll.getGroupId(), actorId);
        boolean isOwnerOrAdmin = member.isCanEditAnyEvent();
        boolean isCreatorWithWrite = member.isCanCreateEvent() && poll.getCreatedBy().equals(actorId);
        if (!isOwnerOrAdmin && !isCreatorWithWrite) {
            throw new ServiceException(ErrorCode.FORBIDDEN,
                    "Chỉ người tạo cuộc bình chọn (có quyền tạo lịch) hoặc Chủ/Phó nhóm mới có quyền thao tác này");
        }
    }

    private Set<Long> collectMemberIds(Connection conn, Long groupId) throws SQLException {
        Set<Long> ids = new LinkedHashSet<>();
        for (GroupMember m : groupDao.findMembers(conn, groupId)) {
            ids.add(m.getUserId());
        }
        return ids;
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
