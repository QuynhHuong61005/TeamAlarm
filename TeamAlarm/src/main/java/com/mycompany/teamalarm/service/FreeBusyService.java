package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.RsvpStatus;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Nghiệp vụ kiểm tra trùng lịch (Conflict Detection) & Tìm giờ trống cho nhóm (Free/Busy Timeline):
 * - Tự động bung lịch lặp lại trong khoảng quét.
 * - Sự kiện CANCELLED và người dùng đã RSVP DECLINED được tính là Rảnh.
 * - RSVP TENTATIVE được tính là cảnh báo nhẹ (TENTATIVE).
 * - Bảo mật riêng tư: ẩn tiêu đề lịch cá nhân/nhóm khác của thành viên khác (chỉ hiện "Bận").
 */
public class FreeBusyService {

    public record MemberConflict(
            Long userId,
            String username,
            String fullName,
            List<FreeBusyAnalyzer.BusyBlock> conflicts) {
    }

    public record ConflictCheckResult(
            boolean hasConflicts,
            int hardConflictCount,
            int tentativeConflictCount,
            List<MemberConflict> memberConflicts) {
    }

    public record GroupFreeBusyResult(
            Long groupId,
            OffsetDateTime from,
            OffsetDateTime to,
            int durationMinutes,
            int workDayStartHour,
            int workDayEndHour,
            List<FreeBusyAnalyzer.MemberBusyData> members,
            List<FreeBusyAnalyzer.SuggestedSlot> suggestions) {
    }

    private final DatabaseManager db;
    private final EventService eventService;
    private final GroupDao groupDao;
    private final UserDao userDao;
    private final PermissionGuard permissionGuard;

    public FreeBusyService(
            DatabaseManager db,
            EventService eventService,
            GroupDao groupDao,
            UserDao userDao,
            PermissionGuard permissionGuard) {
        this.db = db;
        this.eventService = eventService;
        this.groupDao = groupDao;
        this.userDao = userDao;
        this.permissionGuard = permissionGuard;
    }

    public ConflictCheckResult checkConflicts(
            Long actorId,
            Long groupId,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            Long excludeEventId,
            OffsetDateTime excludeOccurrenceStart) {
        if (startTime == null || endTime == null || !endTime.isAfter(startTime)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khoảng thời gian kiểm tra trùng lịch không hợp lệ");
        }
        try (Connection conn = db.getConnection()) {
            List<TargetMember> targets = resolveTargets(conn, actorId, groupId, null);

            List<MemberConflict> memberConflicts = new ArrayList<>();
            int hardCount = 0;
            int tentativeCount = 0;

            for (TargetMember m : targets) {
                List<Event> events = eventService.getExpandedCalendarForUser(
                        conn, m.userId(), startTime, endTime, false);
                List<FreeBusyAnalyzer.BusyBlock> conflicts = new ArrayList<>();
                for (Event ev : events) {
                    if (shouldSkipEvent(ev, excludeEventId, excludeOccurrenceStart)) {
                        continue;
                    }
                    if (!FreeBusyAnalyzer.overlaps(startTime, endTime, ev.getStartTime(), ev.getEndTime())) {
                        continue;
                    }
                    FreeBusyAnalyzer.BusyBlock block = toBusyBlock(ev, actorId, m.userId(), groupId);
                    conflicts.add(block);
                    if (FreeBusyAnalyzer.LEVEL_TENTATIVE.equals(block.busyLevel())) {
                        tentativeCount++;
                    } else {
                        hardCount++;
                    }
                }
                if (!conflicts.isEmpty()) {
                    conflicts.sort(Comparator.comparing(FreeBusyAnalyzer.BusyBlock::startTime));
                    memberConflicts.add(new MemberConflict(m.userId(), m.username(), m.fullName(), conflicts));
                }
            }

            return new ConflictCheckResult(
                    !memberConflicts.isEmpty(),
                    hardCount,
                    tentativeCount,
                    memberConflicts);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi kiểm tra trùng lịch", e);
        }
    }

    public GroupFreeBusyResult getGroupFreeBusy(
            Long actorId,
            Long groupId,
            OffsetDateTime from,
            OffsetDateTime to,
            int durationMinutes,
            int workDayStartHour,
            int workDayEndHour,
            String timezone,
            Long excludeEventId,
            List<Long> filterUserIds) {
        if (groupId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã nhóm (groupId)");
        }
        if (from == null || to == null || !to.isAfter(from)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khoảng thời gian Free/Busy không hợp lệ");
        }
        if (Duration.between(from, to).toDays() > 14) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khoảng thời gian Free/Busy tối đa 14 ngày");
        }
        if (durationMinutes < 15 || durationMinutes > 480) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thời lượng cuộc họp phải từ 15 đến 480 phút");
        }
        if (workDayStartHour < 0 || workDayEndHour > 24 || workDayStartHour >= workDayEndHour) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Khung giờ làm việc trong ngày không hợp lệ");
        }

        ZoneId zone = RecurrenceRule.resolveZone(timezone);

        try (Connection conn = db.getConnection()) {
            List<TargetMember> targets = resolveTargets(conn, actorId, groupId, filterUserIds);
            List<FreeBusyAnalyzer.MemberBusyData> members = new ArrayList<>(targets.size());

            for (TargetMember m : targets) {
                List<Event> events = eventService.getExpandedCalendarForUser(conn, m.userId(), from, to, false);
                List<FreeBusyAnalyzer.BusyBlock> blocks = new ArrayList<>();
                for (Event ev : events) {
                    if (shouldSkipEvent(ev, excludeEventId, null)) {
                        continue;
                    }
                    if (!FreeBusyAnalyzer.overlaps(from, to, ev.getStartTime(), ev.getEndTime())) {
                        continue;
                    }
                    blocks.add(toBusyBlock(ev, actorId, m.userId(), groupId));
                }
                blocks.sort(Comparator.comparing(FreeBusyAnalyzer.BusyBlock::startTime));
                members.add(new FreeBusyAnalyzer.MemberBusyData(
                        m.userId(), m.username(), m.fullName(), m.roleCode(), m.avatarUrl(), blocks));
            }

            List<FreeBusyAnalyzer.SuggestedSlot> suggestions = FreeBusyAnalyzer.findSuggestedSlots(
                    members,
                    from,
                    to,
                    durationMinutes,
                    workDayStartHour,
                    workDayEndHour,
                    zone,
                    OffsetDateTime.now(),
                    8);

            return new GroupFreeBusyResult(
                    groupId, from, to, durationMinutes, workDayStartHour, workDayEndHour, members, suggestions);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải lịch trống nhóm", e);
        }
    }

    private record TargetMember(Long userId, String username, String fullName, String roleCode, String avatarUrl) {
    }

    private List<TargetMember> resolveTargets(
            Connection conn, Long actorId, Long groupId, List<Long> filterUserIds) throws SQLException {
        List<TargetMember> targets = new ArrayList<>();
        if (groupId != null) {
            permissionGuard.requireGroupMember(conn, groupId, actorId);
            List<GroupMember> groupMembers = groupDao.findMembers(conn, groupId);
            Set<Long> filter = (filterUserIds != null && !filterUserIds.isEmpty())
                    ? new HashSet<>(filterUserIds)
                    : null;
            for (GroupMember gm : groupMembers) {
                if (filter != null && !filter.contains(gm.getUserId())) {
                    continue;
                }
                targets.add(new TargetMember(
                        gm.getUserId(),
                        gm.getUsername(),
                        gm.getFullName(),
                        gm.getRoleCode() != null ? gm.getRoleCode().name() : null,
                        gm.getAvatarUrl()));
            }
        } else {
            User actor = userDao.findById(conn, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
            targets.add(new TargetMember(
                    actor.getId(), actor.getUsername(), actor.getFullName(), null, actor.getAvatarUrl()));
        }
        return targets;
    }

    private static boolean shouldSkipEvent(
            Event ev, Long excludeEventId, OffsetDateTime excludeOccurrenceStart) {
        if (ev.getStatus() == EventStatus.CANCELLED) {
            return true;
        }
        if (ev.getCurrentUserRsvp() == RsvpStatus.DECLINED) {
            return true;
        }
        if (excludeEventId != null && excludeEventId.equals(ev.getId())) {
            if (excludeOccurrenceStart == null) {
                return true;
            }
            if (ev.getStartTime() != null && ev.getStartTime().isEqual(excludeOccurrenceStart)) {
                return true;
            }
        }
        return false;
    }

    private static FreeBusyAnalyzer.BusyBlock toBusyBlock(
            Event ev, Long actorId, Long memberUserId, Long targetGroupId) {
        String level = (ev.getCurrentUserRsvp() == RsvpStatus.TENTATIVE)
                ? FreeBusyAnalyzer.LEVEL_TENTATIVE
                : FreeBusyAnalyzer.LEVEL_BUSY;
        boolean canSeeDetails = memberUserId.equals(actorId)
                || (targetGroupId != null && targetGroupId.equals(ev.getGroupId()));
        if (canSeeDetails) {
            return new FreeBusyAnalyzer.BusyBlock(
                    ev.getStartTime(),
                    ev.getEndTime(),
                    level,
                    ev.getTitle(),
                    false,
                    ev.getId(),
                    ev.getGroupName());
        }
        return new FreeBusyAnalyzer.BusyBlock(
                ev.getStartTime(),
                ev.getEndTime(),
                level,
                "Bận",
                true,
                null,
                null);
    }
}
