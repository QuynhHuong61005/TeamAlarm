package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.GroupDao;
import com.mycompany.teamalarm.dao.UserAvatarDao;
import com.mycompany.teamalarm.dao.UserDao;
import com.mycompany.teamalarm.db.DatabaseManager;
import com.mycompany.teamalarm.model.User;
import com.mycompany.teamalarm.model.UserAvatar;
import com.mycompany.teamalarm.model.UserStatus;
import com.mycompany.teamalarm.realtime.RealtimePublisher;
import com.mycompany.teamalarm.util.AvatarImageProcessor;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nghiệp vụ tải lên, đọc và xóa ảnh đại diện lưu trực tiếp trong PostgreSQL (bảng user_avatars).
 * Phát push USER_PROFILE_UPDATED sau khi transaction commit thành công.
 */
public class AvatarService {

    private static final Logger LOG = LoggerFactory.getLogger(AvatarService.class);

    private final DatabaseManager db;
    private final UserDao userDao;
    private final UserAvatarDao userAvatarDao;
    private final GroupDao groupDao;
    private final RealtimePublisher realtimePublisher;

    public AvatarService(
            DatabaseManager db,
            UserDao userDao,
            UserAvatarDao userAvatarDao,
            GroupDao groupDao,
            RealtimePublisher realtimePublisher) {
        this.db = db;
        this.userDao = userDao;
        this.userAvatarDao = userAvatarDao;
        this.groupDao = groupDao;
        this.realtimePublisher = realtimePublisher;
    }

    public User uploadAvatar(Long actorId, byte[] rawBytes) {
        if (actorId == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập");
        }
        AvatarImageProcessor.ProcessedAvatar processed = AvatarImageProcessor.process(rawBytes);

        try {
            User updated = db.inTransaction(conn -> {
                User user = userDao.findById(conn, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
                if (user.getStatus() == UserStatus.LOCKED) {
                    throw new ServiceException(ErrorCode.ACCOUNT_LOCKED, "Tài khoản đã bị khóa");
                }
                if (user.getStatus() != UserStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Tài khoản chưa được kích hoạt");
                }
                userAvatarDao.upsert(conn, new UserAvatar(
                        actorId, processed.contentType(), processed.data(), processed.etag()));
                String avatarUrl = "/api/users/" + actorId + "/avatar?v=" + Instant.now().toEpochMilli();
                return userDao.updateAvatarUrl(conn, actorId, avatarUrl)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
            });
            broadcastProfileUpdated(updated);
            return updated;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi lưu ảnh đại diện", e);
        }
    }

    public User deleteAvatar(Long actorId) {
        if (actorId == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Chưa đăng nhập");
        }
        try {
            User updated = db.inTransaction(conn -> {
                User user = userDao.findById(conn, actorId)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
                if (user.getStatus() == UserStatus.LOCKED) {
                    throw new ServiceException(ErrorCode.ACCOUNT_LOCKED, "Tài khoản đã bị khóa");
                }
                if (user.getStatus() != UserStatus.ACTIVE) {
                    throw new ServiceException(ErrorCode.FORBIDDEN, "Tài khoản chưa được kích hoạt");
                }
                userAvatarDao.deleteByUserId(conn, actorId);
                return userDao.updateAvatarUrl(conn, actorId, null)
                        .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Không tìm thấy người dùng"));
            });
            broadcastProfileUpdated(updated);
            return updated;
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi xóa ảnh đại diện", e);
        }
    }

    public Optional<UserAvatar> getAvatar(Long targetUserId) {
        if (targetUserId == null || targetUserId <= 0) {
            return Optional.empty();
        }
        try {
            return userAvatarDao.findByUserId(targetUserId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi cơ sở dữ liệu khi đọc ảnh đại diện", e);
        }
    }

    private void broadcastProfileUpdated(User updated) {
        if (realtimePublisher == null || updated == null || updated.getId() == null) {
            return;
        }
        try {
            Set<Long> targets = new LinkedHashSet<>();
            targets.add(updated.getId());
            if (groupDao != null) {
                targets.addAll(groupDao.findCoMemberUserIds(updated.getId()));
            }
            realtimePublisher.onUserProfileUpdated(updated, targets);
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Không thể broadcast USER_PROFILE_UPDATED cho userId={}: {}",
                    updated.getId(), e.getMessage());
        }
    }
}
