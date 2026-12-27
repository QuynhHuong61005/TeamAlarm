package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giới hạn tần suất đăng nhập / đăng ký theo cửa sổ trượt (Sliding Window) an toàn đa luồng.
 * - Login: tối đa 10 lần / 60 giây theo IP và theo tài khoản.
 * - Register: tối đa 5 lần / 600 giây theo IP.
 */
public final class AuthRateLimiter {

    private static final int LOGIN_LIMIT = 10;
    private static final long LOGIN_WINDOW_MS = 60_000L;

    private static final int REGISTER_LIMIT = 5;
    private static final long REGISTER_WINDOW_MS = 600_000L;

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
            pruneOldBuckets(nowMs, Math.max(LOGIN_WINDOW_MS, REGISTER_WINDOW_MS));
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
