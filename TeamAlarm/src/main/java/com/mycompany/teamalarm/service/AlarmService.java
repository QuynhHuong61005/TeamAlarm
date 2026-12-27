package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.AlarmFiringDao;
import com.mycompany.teamalarm.dao.EventDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.mail.EmailSender;
import com.mycompany.teamalarm.model.AlarmFiring;
import com.mycompany.teamalarm.model.AlarmFiringStatus;
import com.mycompany.teamalarm.model.AlarmRecipientState;
import com.mycompany.teamalarm.model.AlarmRecipientStateCode;
import com.mycompany.teamalarm.model.Event;
import com.mycompany.teamalarm.model.EventStatus;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.realtime.NoOpRealtimePublisher;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.ws.SessionRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Nghiệp vụ Báo thức nhóm thực thụ (Team Alarm):
 * - Xác nhận đã sẵn sàng (ACK) đồng bộ tắt chuông trên mọi thiết bị của cùng user.
 * - Báo lại (Snooze 5/10/15 phút) bền vững phía PostgreSQL.
 * - Tra cứu bảng điểm danh đồng đội kèm trạng thái online realtime.
 * - Phục hồi báo thức đang treo khi client vừa online lại (AUTH_RESUME).
 */
public class AlarmService {

    private static final Set<Integer> ALLOWED_SNOOZE_MINUTES = Set.of(5, 10, 15);
    private static final long PING_COOLDOWN_SECONDS = 60L;

    public record AlarmStatusView(AlarmFiring firing, List<AlarmRecipientState> teamRoster) {
    }

    private final DatabaseManager db;
    private final AlarmFiringDao alarmFiringDao;
    private final EventDao eventDao;
    private final GroupDao groupDao;
    private final UserDao userDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;
    private final SessionRegistry sessionRegistry;
    private final EmailSender emailSender;

    public AlarmService(
            DatabaseManager db,
            AlarmFiringDao alarmFiringDao,
            EventDao eventDao,
            GroupDao groupDao,
            UserDao userDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher,
            SessionRegistry sessionRegistry,
            EmailSender emailSender) {
        this.db = db;
        this.alarmFiringDao = alarmFiringDao;
        this.eventDao = eventDao;
        this.groupDao = groupDao;
        this.userDao = userDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = (realtimePublisher != null) ? realtimePublisher : NoOpRealtimePublisher.INSTANCE;
        this.sessionRegistry = sessionRegistry;
        this.emailSender = emailSender;
    }

    public AlarmStatusView acknowledge(Long actorId, Long firingId) {
        if (firingId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã phiên báo thức (firingId)");
        }
        try {
            record Outcome(AlarmFiring firing, List<AlarmRecipientState> roster, Set<Long> groupMemberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                AlarmFiring firing = alarmFiringDao.findFiringWithEvent(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức"));
                if (firing.getStatus() != AlarmFiringStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Phiên báo thức này không còn hiệu lực");
                }
                AlarmRecipientState rec = alarmFiringDao.findRecipientStateForUpdate(conn, firingId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.FORBIDDEN, "Bạn không thuộc danh sách nhận báo thức này"));
                if (rec.getState() == AlarmRecipientStateCode.SUPERSEDED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Báo thức này đã được thay thế hoặc hủy");
                }
                if (rec.getState() != AlarmRecipientStateCode.ACKED) {
                    alarmFiringDao.markAcked(conn, firingId, actorId);
                }

                List<AlarmRecipientState> roster = List.of();
                Set<Long> memberIds = Set.of();
                if (firing.getGroupId() != null) {
                    roster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, firingId));
                    memberIds = collectGroupMemberIds(conn, firing.getGroupId());
                }
                return new Outcome(firing, roster, memberIds);
            });

            // Đồng bộ tắt chuông trên mọi tab/thiết bị của chính actorId
            realtimePublisher.onAlarmDismissed(firingId, "ACKED", null, Set.of(actorId));
            if (outcome.firing().getGroupId() != null && !outcome.groupMemberIds().isEmpty()) {
                realtimePublisher.onAlarmStateChanged(
                        firingId,
                        outcome.firing().getEventId(),
                        outcome.firing().getOccurrenceStart(),
                        outcome.roster(),
                        outcome.groupMemberIds());
            }
            return new AlarmStatusView(outcome.firing(), outcome.roster());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xác nhận báo thức", e);
        }
    }

    public AlarmStatusView snooze(Long actorId, Long firingId, int snoozeMinutes) {
        if (firingId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã phiên báo thức (firingId)");
        }
        if (!ALLOWED_SNOOZE_MINUTES.contains(snoozeMinutes)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Thời gian báo lại không hợp lệ (chỉ chấp nhận 5, 10 hoặc 15 phút)");
        }
        try {
            record Outcome(
                    AlarmFiring firing,
                    OffsetDateTime snoozeUntil,
                    List<AlarmRecipientState> roster,
                    Set<Long> groupMemberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                AlarmFiring firing = alarmFiringDao.findFiringWithEvent(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức"));
                if (firing.getStatus() != AlarmFiringStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Phiên báo thức này không còn hiệu lực");
                }
                Event event = eventDao.findById(conn, firing.getEventId(), actorId).orElse(null);
                if (event == null || event.getStatus() != EventStatus.SCHEDULED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Sự kiện không còn ở trạng thái đang diễn ra");
                }
                if (!alarmFiringDao.isFiringOccurrenceStillOpen(conn, firingId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Sự kiện đã kết thúc, không thể báo lại (Snooze)");
                }
                AlarmRecipientState rec = alarmFiringDao.findRecipientStateForUpdate(conn, firingId, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.FORBIDDEN, "Bạn không thuộc danh sách nhận báo thức này"));
                if (rec.getState() == AlarmRecipientStateCode.ACKED) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Bạn đã xác nhận sẵn sàng cho báo thức này");
                }
                if (rec.getState() == AlarmRecipientStateCode.SUPERSEDED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Báo thức này đã được thay thế hoặc hủy");
                }
                alarmFiringDao.markSnoozed(conn, firingId, actorId, snoozeMinutes);
                AlarmRecipientState updated = alarmFiringDao.findRecipientStateForUpdate(conn, firingId, actorId).orElse(rec);

                List<AlarmRecipientState> roster = List.of();
                Set<Long> memberIds = Set.of();
                if (firing.getGroupId() != null) {
                    roster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, firingId));
                    memberIds = collectGroupMemberIds(conn, firing.getGroupId());
                }
                return new Outcome(firing, updated.getSnoozeUntil(), roster, memberIds);
            });

            realtimePublisher.onAlarmDismissed(firingId, "SNOOZED", outcome.snoozeUntil(), Set.of(actorId));
            if (outcome.firing().getGroupId() != null && !outcome.groupMemberIds().isEmpty()) {
                realtimePublisher.onAlarmStateChanged(
                        firingId,
                        outcome.firing().getEventId(),
                        outcome.firing().getOccurrenceStart(),
                        outcome.roster(),
                        outcome.groupMemberIds());
            }
            return new AlarmStatusView(outcome.firing(), outcome.roster());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi hẹn báo lại", e);
        }
    }

    public AlarmStatusView pingRecipient(Long actorId, Long firingId, Long targetUserId) {
        if (firingId == null || targetUserId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã phiên báo thức hoặc người nhận");
        }
        if (actorId.equals(targetUserId)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Bạn không thể tự nhắc lại chính mình");
        }
        try {
            record Outcome(
                    AlarmFiring firing,
                    User actor,
                    User target,
                    Notification notif,
                    List<AlarmRecipientState> roster,
                    Set<Long> groupMemberIds) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                AlarmFiring firing = alarmFiringDao.findFiringWithEvent(conn, firingId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy phiên báo thức"));
                if (firing.getGroupId() == null) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Chức năng nhắc lại (Ping) chỉ áp dụng cho lịch nhóm");
                }
                if (firing.getStatus() != AlarmFiringStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Phiên báo thức này không còn hiệu lực");
                }
                Event event = eventDao.findById(conn, firing.getEventId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
                if (event.getStatus() != EventStatus.SCHEDULED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Sự kiện không còn ở trạng thái đang diễn ra");
                }
                if (!alarmFiringDao.isFiringOccurrenceStillOpen(conn, firingId)) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Sự kiện đã kết thúc, không thể nhắc lại");
                }
                GroupMember actorMember = permissionGuard.requireGroupMember(conn, firing.getGroupId(), actorId);
                boolean canPing = event.getCreatedBy().equals(actorId) || actorMember.isCanEditAnyEvent();
                if (!canPing) {
                    throw new ServiceException(ErrorCode.FORBIDDEN,
                            "Chỉ người tạo lịch hoặc Chủ/Phó nhóm (OWNER/ADMIN) mới có quyền nhắc lại thành viên");
                }

                AlarmRecipientState rec = alarmFiringDao.findRecipientStateForUpdate(conn, firingId, targetUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND,
                                "Thành viên này không nằm trong danh sách nhận báo thức"));
                if (rec.getState() == AlarmRecipientStateCode.ACKED) {
                    throw new ServiceException(ErrorCode.DUPLICATE_CONFLICT, "Thành viên này đã xác nhận sẵn sàng");
                }
                if (rec.getState() == AlarmRecipientStateCode.SUPERSEDED) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Trạng thái báo thức của thành viên này không còn hiệu lực");
                }

                long retryAfter = alarmFiringDao.getPingRetryAfterSeconds(conn, firingId, targetUserId, PING_COOLDOWN_SECONDS);
                if (retryAfter > 0L) {
                    throw new ServiceException(
                            ErrorCode.RATE_LIMITED,
                            "Vui lòng đợi " + retryAfter + " giây nữa trước khi nhắc lại thành viên này",
                            Map.of("retryAfterSeconds", retryAfter));
                }

                alarmFiringDao.recordPingAndWake(conn, firingId, targetUserId, actorId);
                User actor = userDao.findById(conn, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người gửi"));
                User target = userDao.findById(conn, targetUserId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người nhận"));

                String title = "Nhắc khẩn từ " + actor.getFullName();
                String msg = String.format("%s đang chờ bạn xác nhận sẵn sàng cho sự kiện \"%s\" (%s).",
                        actor.getFullName(), firing.getEventTitle(),
                        firing.getGroupName() != null ? firing.getGroupName() : "Nhóm");
                Notification notif = notificationDao.insert(conn, new Notification(
                        targetUserId, firing.getEventId(), firing.getReminderId(),
                        NotificationType.ALARM_PING, title, msg));

                List<AlarmRecipientState> roster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, firingId));
                Set<Long> memberIds = collectGroupMemberIds(conn, firing.getGroupId());
                return new Outcome(firing, actor, target, notif, roster, memberIds);
            });

            // Sau commit: đẩy notification, re-ring mục tiêu, cập nhật bảng điểm danh, và email fallback nếu offline
            realtimePublisher.onNotificationsCreated(List.of(outcome.notif()));
            AlarmFiring af = outcome.firing();
            RealtimePublisher.AlarmTriggerMessage pingMsg = new RealtimePublisher.AlarmTriggerMessage(
                    af.getId(),
                    af.getReminderId(),
                    af.getEventId(),
                    af.getRemindBeforeMinutes(),
                    "WEBSOCKET",
                    af.getEventTitle(),
                    af.getEventDescription(),
                    af.getEventLocation(),
                    af.getEventMeetingUrl(),
                    af.getOccurrenceStart(),
                    af.getOccurrenceEnd(),
                    af.getGroupId(),
                    af.getGroupName(),
                    af.getEventCreatedBy(),
                    "PING",
                    outcome.actor().getFullName(),
                    outcome.roster());
            realtimePublisher.onAlarmTriggered(pingMsg, Set.of(targetUserId));
            realtimePublisher.onAlarmStateChanged(
                    af.getId(), af.getEventId(), af.getOccurrenceStart(), outcome.roster(), outcome.groupMemberIds());

            boolean targetOnline = sessionRegistry != null && sessionRegistry.isOnline(targetUserId);
            if (!targetOnline && emailSender != null) {
                emailSender.sendAlarmPingAsync(af, outcome.actor(), outcome.target());
            }
            return new AlarmStatusView(af, outcome.roster());
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi gửi nhắc khẩn", e);
        }
    }

    public Optional<AlarmStatusView> getEventAlarmStatus(Long actorId, Long eventId, OffsetDateTime occurrenceStart) {
        if (eventId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã sự kiện (eventId)");
        }
        try (Connection conn = db.getConnection()) {
            Event event = eventDao.findById(conn, eventId, actorId)
                    .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy sự kiện"));
            permissionGuard.requireCanViewEvent(conn, event, actorId);

            Optional<AlarmFiring> firingOpt = alarmFiringDao.findLatestFiringForEvent(conn, eventId, occurrenceStart);
            if (firingOpt.isEmpty()) {
                return Optional.empty();
            }
            AlarmFiring firing = firingOpt.get();
            List<AlarmRecipientState> roster = enrichOnline(alarmFiringDao.findRosterByFiringId(conn, firing.getId()));
            return Optional.of(new AlarmStatusView(firing, roster));
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải trạng thái báo thức", e);
        }
    }

    public List<RealtimePublisher.AlarmTriggerMessage> getCatchUpAlarmsForUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        try (Connection conn = db.getConnection()) {
            List<AlarmFiring> firings = alarmFiringDao.findActivePendingFiringsForUser(conn, userId);
            if (firings.isEmpty()) {
                return List.of();
            }
            List<Long> groupFiringIds = firings.stream()
                    .filter(af -> af.getGroupId() != null)
                    .map(AlarmFiring::getId)
                    .toList();
            Map<Long, List<AlarmRecipientState>> rostersByFiring = alarmFiringDao.findRostersByFiringIds(conn, groupFiringIds);

            if (sessionRegistry != null && !rostersByFiring.isEmpty()) {
                Set<Long> allCandidateIds = new HashSet<>();
                for (List<AlarmRecipientState> rList : rostersByFiring.values()) {
                    for (AlarmRecipientState item : rList) {
                        allCandidateIds.add(item.getUserId());
                    }
                }
                Set<Long> onlineIds = sessionRegistry.getOnlineUserIds(allCandidateIds);
                for (List<AlarmRecipientState> rList : rostersByFiring.values()) {
                    for (AlarmRecipientState item : rList) {
                        item.setOnline(onlineIds.contains(item.getUserId()));
                    }
                }
            }

            List<RealtimePublisher.AlarmTriggerMessage> messages = new ArrayList<>(firings.size());
            for (AlarmFiring af : firings) {
                List<AlarmRecipientState> roster = (af.getGroupId() != null)
                        ? rostersByFiring.getOrDefault(af.getId(), List.of())
                        : null;
                messages.add(new RealtimePublisher.AlarmTriggerMessage(
                        af.getId(),
                        af.getReminderId(),
                        af.getEventId(),
                        af.getRemindBeforeMinutes(),
                        "WEBSOCKET",
                        af.getEventTitle(),
                        af.getEventDescription(),
                        af.getEventLocation(),
                        af.getEventMeetingUrl(),
                        af.getOccurrenceStart(),
                        af.getOccurrenceEnd(),
                        af.getGroupId(),
                        af.getGroupName(),
                        af.getEventCreatedBy(),
                        "CATCH_UP",
                        null,
                        roster));
            }
            return messages;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi phục hồi báo thức", e);
        }
    }

    public List<AlarmRecipientState> enrichOnline(List<AlarmRecipientState> roster) {
        if (roster == null || roster.isEmpty() || sessionRegistry == null) {
            return roster != null ? roster : List.of();
        }
        List<Long> ids = roster.stream().map(AlarmRecipientState::getUserId).toList();
        Set<Long> onlineIds = sessionRegistry.getOnlineUserIds(ids);
        for (AlarmRecipientState item : roster) {
            item.setOnline(onlineIds.contains(item.getUserId()));
        }
        return roster;
    }

    private Set<Long> collectGroupMemberIds(Connection conn, Long groupId) throws SQLException {
        Set<Long> ids = new LinkedHashSet<>();
        for (GroupMember m : groupDao.findMembers(conn, groupId)) {
            ids.add(m.getUserId());
        }
        return ids;
    }
}
