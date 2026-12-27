package com.mycompany.teamalarm.util;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Kiểm tra & chuẩn hóa đường dẫn phòng họp trực tuyến (meeting_url):
 * - Null hoặc chuỗi trắng => null
 * - Tối đa 2048 ký tự
 * - Chỉ cho phép giao thức http:// hoặc https:// kèm host hợp lệ (chống XSS javascript:/data:/file:).
 */
public final class MeetingUrlValidator {

    public static final int MAX_LENGTH = 2048;

    private MeetingUrlValidator() {
    }

    public static String normalizeAndValidate(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_LENGTH) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Link họp tối đa " + MAX_LENGTH + " ký tự.");
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Link họp không đúng định dạng URL.");
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Link họp phải bắt đầu bằng http:// hoặc https://.");
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Link họp chỉ hỗ trợ giao thức http:// hoặc https://.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new ServiceException(
                    ErrorCode.VALIDATION_ERROR,
                    "Link họp thiếu tên miền hợp lệ.");
        }
        return trimmed;
    }

    public static String tryNormalizeOrNull(String raw) {
        try {
            return normalizeAndValidate(raw);
        } catch (ServiceException e) {
            return null;
        }
    }

    /**
     * Ngữ nghĩa 3 trạng thái cho thao tác UPDATE / FINALIZE:
     * - incoming == null  => giữ nguyên giá trị cũ (existing)
     * - incoming is blank => xóa về null
     * - ngược lại         => chuẩn hóa & kiểm tra hợp lệ
     */
    public static String resolveUpdatedUrl(String incoming, String existing) {
        if (incoming == null) {
            return existing;
        }
        if (incoming.isBlank()) {
            return null;
        }
        return normalizeAndValidate(incoming);
    }
}
