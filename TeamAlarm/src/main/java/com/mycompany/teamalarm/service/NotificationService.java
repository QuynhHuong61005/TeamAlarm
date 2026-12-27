package com.mycompany.teamalarm.service;

import com.mycompany.teamalarm.dao.NotificationDao;
import com.mycompany.teamalarm.model.Notification;
import java.sql.SQLException;
import java.util.List;

/**
 * Nghiệp vụ quản lý thông báo (đẩy bù khi reconnect, lịch sử, đếm chưa đọc, đánh dấu đã đẩy / đã đọc).
 */
public class NotificationService {

    private final NotificationDao notificationDao;

    public NotificationService(NotificationDao notificationDao) {
        this.notificationDao = notificationDao;
    }

    public List<Notification> getUndelivered(Long userId) {
        try {
            return notificationDao.findUndeliveredByUser(userId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải thông báo chưa gửi", e);
        }
    }

    public List<Notification> getRecent(Long userId, int limit, boolean unreadOnly) {
        try {
            return notificationDao.findRecentByUser(userId, limit, unreadOnly);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi tải lịch sử thông báo", e);
        }
    }

    public long countUnread(Long userId) {
        try {
            return notificationDao.countUnread(userId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi đếm thông báo chưa đọc", e);
        }
    }

    public boolean markDelivered(Long notificationId) {
        try {
            return notificationDao.markDelivered(notificationId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi cập nhật trạng thái đã gửi", e);
        }
    }

    public int markDeliveredBatch(List<Long> notificationIds) {
        try {
            return notificationDao.markDeliveredBatch(notificationIds);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi cập nhật trạng thái đã gửi theo lô", e);
        }
    }

    public boolean markRead(Long userId, Long notificationId) {
        try {
            return notificationDao.markRead(notificationId, userId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi đánh dấu đã đọc", e);
        }
    }

    public int markAllRead(Long userId) {
        try {
            return notificationDao.markAllRead(userId);
        } catch (SQLException e) {
            throw new ServiceException(ErrorCode.INTERNAL_ERROR, "Lỗi khi đánh dấu tất cả đã đọc", e);
        }
    }
}
