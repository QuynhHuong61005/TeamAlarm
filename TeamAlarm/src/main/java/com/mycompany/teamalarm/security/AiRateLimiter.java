package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giới hạn tần suất gọi trợ lý AI theo từng người dùng (Sliding Window 60 giây).
 */
public final class AiRateLimiter {

    private static final long WINDOW_MS = 60_000L;

    private final int maxRequestsPerMinute;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    public AiRateLimiter(int maxRequestsPerMinute) {
        this(maxRequestsPerMinute, Clock.systemUTC());
    }

    public AiRateLimiter(int maxRequestsPerMinute, Clock clock) {
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
        this.clock = clock;
    }

    public void checkUser(Long userId) {
        long now = clock.millis();
        String key = "ai:user:" + userId;
        if (!allow(key, now)) {
            throw new ServiceException(
                    ErrorCode.RATE_LIMITED,
                    "Bạn đã dùng AI quá nhanh. Vui lòng thử lại sau ít giây.");
        }
    }

    private boolean allow(String key, long nowMs) {
        Deque<Long> deque = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        long cutoff = nowMs - WINDOW_MS;
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            if (deque.size() >= maxRequestsPerMinute) {
                return false;
            }
            deque.addLast(nowMs);
        }
        if (buckets.size() > 10_000) {
            pruneOldBuckets(nowMs);
        }
        return true;
    }

    private void pruneOldBuckets(long nowMs) {
        long cutoff = nowMs - WINDOW_MS;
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
}
