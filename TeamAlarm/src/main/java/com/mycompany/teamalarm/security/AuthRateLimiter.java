package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giới hạn tần suất đăng nhập / đăng ký / quên & đặt lại mật khẩu theo cửa sổ trượt (Sliding Window) an toàn đa luồng.
 * - Login: tối đa 10 lần / 60 giây theo IP và theo tài khoản.
 * - Register: tối đa 5 lần / 600 giây theo IP.
 * - Forgot Password: tối đa 5 lần / 15 phút theo IP, 3 lần / 15 phút theo tài khoản, cooldown 60 giây theo tài khoản.
 * - Reset Password: tối đa 10 lần / 15 phút theo IP và theo tài khoản.
 */
public final class AuthRateLimiter {

    private static final int LOGIN_LIMIT = 10;
    private static final long LOGIN_WINDOW_MS = 60_000L;

    private static final int REGISTER_LIMIT = 5;
    private static final long REGISTER_WINDOW_MS = 600_000L;

    private static final int FORGOT_IP_LIMIT = 5;
    private static final int FORGOT_ID_LIMIT = 3;
    private static final long FORGOT_WINDOW_MS = 900_000L;
    private static final long FORGOT_COOLDOWN_MS = 60_000L;

    private static final int RESET_LIMIT = 10;
    private static final long RESET_WINDOW_MS = 900_000L;

    private static final int INVITE_LOOKUP_LIMIT = 30;
    private static final long INVITE_LOOKUP_WINDOW_MS = 60_000L;

    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    public AuthRateLimiter() {
        this(Clock.systemUTC());
    }

    public AuthRateLimiter(Clock clock) {
        this.clock = clock;
    }

    public void checkLogin(String clientIp, String identifier) {
        long now = clock.millis();
        String ipKey = "login:ip:" + normalizeKey(clientIp, "unknown");
        if (!allow(ipKey, LOGIN_LIMIT, LOGIN_WINDOW_MS, now)) {
            throw new ServiceException(ErrorCode.RATE_LIMITED,
                    "Bạn đã thử đăng nhập quá nhiều lần. Vui lòng thử lại sau 1 phút.");
        }
        if (identifier != null && !identifier.isBlank()) {
            String idKey = "login:id:" + identifier.trim().toLowerCase();
            if (!allow(idKey, LOGIN_LIMIT, LOGIN_WINDOW_MS, now)) {
                throw new ServiceException(ErrorCode.RATE_LIMITED,
                        "Tài khoản này đang bị giới hạn đăng nhập tạm thời. Vui lòng thử lại sau 1 phút.");
            }
        }
    }

    public void checkRegister(String clientIp) {
        long now = clock.millis();
        String ipKey = "register:ip:" + normalizeKey(clientIp, "unknown");
        if (!allow(ipKey, REGISTER_LIMIT, REGISTER_WINDOW_MS, now)) {
            throw new ServiceException(ErrorCode.RATE_LIMITED,
                    "Bạn đã tạo quá nhiều tài khoản từ địa chỉ này. Vui lòng thử lại sau ít phút.");
        }
    }

    public void checkForgotPassword(String clientIp, String identifier) {
        long now = clock.millis();
        String normId = normalizeKey(identifier, null);
        // Kiểm tra cooldown theo identifier trước khi tăng bộ đếm IP/ID để không lộ sự tồn tại tài khoản
        if (normId != null) {
            String cooldownKey = "forgot:cooldown:" + normId;
            long remainingMs = remainingCooldownMs(cooldownKey, FORGOT_COOLDOWN_MS, now);
            if (remainingMs > 0) {
                long retryAfterSec = Math.max(1L, (remainingMs + 999L) / 1000L);
                throw new ServiceException(
                        ErrorCode.RATE_LIMITED,
                        "Vui lòng chờ " + retryAfterSec + " giây trước khi yêu cầu mã OTP mới.",
                        Map.of("retryAfterSeconds", retryAfterSec));
            }
        }
        String ipKey = "forgot:ip:" + normalizeKey(clientIp, "unknown");
        if (!allow(ipKey, FORGOT_IP_LIMIT, FORGOT_WINDOW_MS, now)) {
            throw new ServiceException(ErrorCode.RATE_LIMITED,
                    "Bạn đã yêu cầu đặt lại mật khẩu quá nhiều lần. Vui lòng thử lại sau ít phút.");
        }
        if (normId != null) {
            String idKey = "forgot:id:" + normId;
            if (!allow(idKey, FORGOT_ID_LIMIT, FORGOT_WINDOW_MS, now)) {
                throw new ServiceException(ErrorCode.RATE_LIMITED,
                        "Tài khoản này đã đạt giới hạn yêu cầu OTP tạm thời. Vui lòng thử lại sau 15 phút.");
            }
            recordTimestamp("forgot:cooldown:" + normId, FORGOT_COOLDOWN_MS, now);
        }
    }

    public void checkResetPassword(String clientIp, String identifier) {
        long now = clock.millis();
        String ipKey = "reset:ip:" + normalizeKey(clientIp, "unknown");
        if (!allow(ipKey, RESET_LIMIT, RESET_WINDOW_MS, now)) {
            throw new ServiceException(ErrorCode.RATE_LIMITED,
                    "Bạn đã thử xác nhận OTP quá nhiều lần. Vui lòng thử lại sau ít phút.");
        }
        String normId = normalizeKey(identifier, null);
        if (normId != null) {
            String idKey = "reset:id:" + normId;
            if (!allow(idKey, RESET_LIMIT, RESET_WINDOW_MS, now)) {
                throw new ServiceException(ErrorCode.RATE_LIMITED,
                        "Tài khoản này đang bị giới hạn xác nhận OTP tạm thời. Vui lòng thử lại sau ít phút.");
            }
        }
    }

    public void checkInviteLinkLookup(String clientIp) {
        long now = clock.millis();
        String ipKey = "invite:ip:" + normalizeKey(clientIp, "unknown");
        if (!allow(ipKey, INVITE_LOOKUP_LIMIT, INVITE_LOOKUP_WINDOW_MS, now)) {
            throw new ServiceException(ErrorCode.RATE_LIMITED,
                    "Bạn đang kiểm tra mã mời quá nhanh. Vui lòng thử lại sau 1 phút.");
        }
    }

    private long remainingCooldownMs(String key, long cooldownMs, long nowMs) {
        Deque<Long> deque = buckets.get(key);
        if (deque == null) {
            return 0L;
        }
        synchronized (deque) {
            Long last = deque.peekLast();
            if (last == null) {
                return 0L;
            }
            long elapsed = nowMs - last;
            return (elapsed >= 0 && elapsed < cooldownMs) ? (cooldownMs - elapsed) : 0L;
        }
    }

    private void recordTimestamp(String key, long windowMs, long nowMs) {
        Deque<Long> deque = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        long cutoff = nowMs - windowMs;
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            deque.addLast(nowMs);
        }
    }

    private boolean allow(String key, int maxRequests, long windowMs, long nowMs) {
        Deque<Long> deque = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        long cutoff = nowMs - windowMs;
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            if (deque.size() >= maxRequests) {
                return false;
            }
            deque.addLast(nowMs);
        }
        if (buckets.size() > 10_000) {
            pruneOldBuckets(nowMs, Math.max(Math.max(LOGIN_WINDOW_MS, REGISTER_WINDOW_MS), FORGOT_WINDOW_MS));
        }
        return true;
    }

    private void pruneOldBuckets(long nowMs, long maxWindowMs) {
        long cutoff = nowMs - maxWindowMs;
        buckets.entrySet().removeIf(entry -> {
            Deque<Long> d = entry.getValue();
            synchronized (d) {
                while (!d.isEmpty() && d.peekFirst() <= cutoff) {
                    d.pollFirst();
                }
                return d.isEmpty();
            }
        });
    }

    private static String normalizeKey(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim().toLowerCase();
    }
}
