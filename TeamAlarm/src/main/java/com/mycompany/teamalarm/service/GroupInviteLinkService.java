package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.EventParticipantDao;
import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.GroupInviteLinkDao;
import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.Group;
import com.mycompany.teamalarm.model.GroupInviteLink;
import com.mycompany.teamalarm.model.GroupMember;
import com.mycompany.teamalarm.model.GroupRoleCode;
import com.mycompany.teamalarm.model.Notification;
import com.mycompany.teamalarm.model.NotificationType;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Nghiệp vụ tạo/xem/thu hồi Link mời nhóm và tham gia nhóm bằng mã mời (/join/:code).
 * Dùng khóa dòng FOR UPDATE khi tham gia để chống vượt giới hạn lượt dùng khi nhiều người bấm cùng lúc.
 */
public class GroupInviteLinkService {

    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DatabaseManager db;
    private final GroupInviteLinkDao linkDao;
    private final GroupDao groupDao;
    private final EventParticipantDao participantDao;
    private final UserDao userDao;
    private final NotificationDao notificationDao;
    private final PermissionGuard permissionGuard;
    private final RealtimePublisher realtimePublisher;

    public GroupInviteLinkService(
            DatabaseManager db,
            GroupInviteLinkDao linkDao,
            GroupDao groupDao,
            EventParticipantDao participantDao,
            UserDao userDao,
            NotificationDao notificationDao,
            PermissionGuard permissionGuard,
            RealtimePublisher realtimePublisher) {
        this.db = db;
        this.linkDao = linkDao;
        this.groupDao = groupDao;
        this.participantDao = participantDao;
        this.userDao = userDao;
        this.notificationDao = notificationDao;
        this.permissionGuard = permissionGuard;
        this.realtimePublisher = realtimePublisher;
    }

    public record InviteLinkPreview(
            boolean valid,
            String reason,
            String code,
            Long groupId,
            String groupName,
            String groupDescription,
            int memberCount,
            GroupRoleCode intendedRole,
            OffsetDateTime expiresAt,
            Integer remainingUses) {
    }

    public record JoinResult(Group group, GroupMember member, boolean alreadyMember) {
    }

    public GroupInviteLink createInviteLink(
            Long actorId,
            Long groupId,
            GroupRoleCode intendedRole,
            Integer expiresInHours,
            Integer maxUses) {
        GroupRoleCode role = (intendedRole != null) ? intendedRole : GroupRoleCode.EDITOR;
        if (role == GroupRoleCode.OWNER) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Không thể tạo link mời với vai trò OWNER");
        }
        if (maxUses != null && (maxUses < 1 || maxUses > 1000)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Giới hạn lượt dùng phải từ 1 đến 1000");
        }
        if (expiresInHours != null && (expiresInHours < 1 || expiresInHours > 8760)) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thời hạn link phải từ 1 giờ đến 365 ngày");
        }

        OffsetDateTime expiresAt = (expiresInHours != null)
                ? OffsetDateTime.now().plusHours(expiresInHours)
                : null;

        try {
            return db.inTransaction(conn -> {
                GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
                permissionGuard.requireCanManageTargetRole(actor, role);
                for (int attempt = 0; attempt < 5; attempt++) {
                    String code = generateCode();
                    if (linkDao.findByCode(conn, code).isEmpty()) {
                        return linkDao.insert(conn, groupId, actorId, code, role, maxUses, expiresAt);
                    }
                }
                throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Không thể sinh mã mời duy nhất, vui lòng thử lại");
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tạo link mời nhóm", e);
        }
    }

    public List<GroupInviteLink> listGroupInviteLinks(Long actorId, Long groupId) {
        try (Connection conn = db.getConnection()) {
            GroupMember actor = permissionGuard.requireGroupMember(conn, groupId, actorId);
            if (!actor.isCanManageMembers()) {
                throw new ServiceException(ErrorCode.FORBIDDEN, "Bạn không có quyền quản lý link mời của nhóm");
            }
            return linkDao.findByGroup(conn, groupId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tải danh sách link mời", e);
        }
    }

    public GroupInviteLink revokeInviteLink(Long actorId, Long linkId) {
        if (linkId == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Thiếu mã link mời");
        }
        try {
            return db.inTransaction(conn -> {
                GroupInviteLink link = linkDao.findById(conn, linkId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy link mời"));
                GroupMember actor = permissionGuard.requireGroupMember(conn, link.getGroupId(), actorId);
                permissionGuard.requireCanManageTargetRole(actor, link.getIntendedRole());
                linkDao.revoke(conn, linkId);
                return linkDao.findById(conn, linkId).orElse(link);
            });
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi thu hồi link mời", e);
        }
    }

    public InviteLinkPreview previewInviteLink(String rawCode) {
        String code = normalizeCode(rawCode);
        if (code == null) {
            return new InviteLinkPreview(false, "Mã mời không hợp lệ", "", null, null, null, 0, null, null, null);
        }
        try {
            Optional<GroupInviteLink> opt = linkDao.findByCode(code);
            if (opt.isEmpty()) {
                return new InviteLinkPreview(false, "Mã mời không tồn tại", code, null, null, null, 0, null, null, null);
            }
            GroupInviteLink link = opt.get();
            String invalidReason = checkValidityReason(link);
            Integer remaining = (link.getMaxUses() != null)
                    ? Math.max(0, link.getMaxUses() - link.getUseCount())
                    : null;
            return new InviteLinkPreview(
                    invalidReason == null,
                    invalidReason,
                    link.getCode(),
                    link.getGroupId(),
                    link.getGroupName(),
                    link.getGroupDescription(),
                    link.getMemberCount(),
                    link.getIntendedRole(),
                    link.getExpiresAt(),
                    remaining);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi kiểm tra mã mời", e);
        }
    }

    public JoinResult joinByCode(Long actorId, String rawCode) {
        String code = normalizeCode(rawCode);
        if (code == null) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Mã mời không hợp lệ");
        }
        try {
            record Outcome(JoinResult result, Set<Long> memberIds, Notification notif) {
            }
            Outcome outcome = db.inTransaction(conn -> {
                User actor = userDao.findById(conn, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.UNAUTHORIZED, "Tài khoản không tồn tại"));
                if (actor.getStatus() == UserStatus.LOCKED) {
                    throw new ServiceException(ErrorCode.ACCOUNT_LOCKED, "Tài khoản đã bị khóa");
                }
                if (actor.getStatus() != UserStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Tài khoản chưa được kích hoạt");
                }

                GroupInviteLink link = linkDao.findByCodeForUpdate(conn, code)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Mã mời không tồn tại"));

                Optional<GroupMember> existing = groupDao.findMember(conn, link.getGroupId(), actorId);
                if (existing.isPresent()) {
                    Group g = groupDao.findById(conn, link.getGroupId())
                            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm"));
                    g.setCurrentUserRole(existing.get().getRoleCode());
                    return new Outcome(new JoinResult(g, existing.get(), true), Set.of(), null);
                }

                String invalidReason = checkValidityReason(link);
                if (invalidReason != null) {
                    throw new ServiceException(ErrorCode.VALIDATION_ERROR, invalidReason);
                }

                groupDao.addMember(conn, link.getGroupId(), actorId, link.getIntendedRole());
                participantDao.addUserToFutureGroupEvents(conn, link.getGroupId(), actorId);
                linkDao.incrementUseCount(conn, link.getId());

                GroupMember joined = groupDao.findMember(conn, link.getGroupId(), actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.INTERNAL_ERROR, "Không thể tải thành viên mới"));
                Group group = groupDao.findById(conn, link.getGroupId())
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy nhóm"));
                group.setCurrentUserRole(joined.getRoleCode());

                List<GroupMember> members = groupDao.findMembers(conn, link.getGroupId());
                Set<Long> memberIds = new LinkedHashSet<>();
                for (GroupMember m : members) {
                    memberIds.add(m.getUserId());
                }
                group.setMemberCount(memberIds.size());

                Notification notif = null;
                if (!link.getCreatedBy().equals(actorId)) {
                    notif = notificationDao.insert(conn, new Notification(
                            link.getCreatedBy(), null, null, NotificationType.GROUP_INVITE,
                            "Thành viên mới tham gia nhóm",
                            actor.getFullName() + " vừa tham gia nhóm \"" + group.getName() + "\" qua mã mời " + link.getCode() + "."));
                }
                return new Outcome(new JoinResult(group, joined, false), memberIds, notif);
            });

            if (!outcome.result().alreadyMember() && realtimePublisher != null) {
                realtimePublisher.onGroupChanged("MEMBER_JOINED", outcome.result().group().getId(), outcome.memberIds());
                if (outcome.notif() != null) {
                    realtimePublisher.onNotificationsCreated(List.of(outcome.notif()));
                }
            }
            return outcome.result();
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi tham gia nhóm", e);
        }
    }

    private static String checkValidityReason(GroupInviteLink link) {
        if (link.getRevokedAt() != null) {
            return "Link mời này đã bị thu hồi.";
        }
        if (link.getExpiresAt() != null && !link.getExpiresAt().isAfter(OffsetDateTime.now())) {
            return "Link mời này đã hết hạn.";
        }
        if (link.getMaxUses() != null && link.getUseCount() >= link.getMaxUses()) {
            return "Link mời này đã hết lượt sử dụng.";
        }
        return null;
    }

    private static String normalizeCode(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        if (trimmed.isEmpty() || trimmed.length() > 24 || !trimmed.matches("^[A-Z0-9-]+$")) {
            return null;
        }
        return trimmed;
    }

    private static String generateCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
