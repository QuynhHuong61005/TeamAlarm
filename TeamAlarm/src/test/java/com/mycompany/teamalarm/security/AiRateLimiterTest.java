package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AiRateLimiterTest {

    @Test
    void allowsConfiguredLimitPerUserAndResetsAfterMinuteWindow() {
        SecurityPrimitivesTest.MutableClock clock =
                new SecurityPrimitivesTest.MutableClock(Instant.parse("2026-12-26T15:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(3, clock);

        assertDoesNotThrow(() -> limiter.checkUser(10L));
        assertDoesNotThrow(() -> limiter.checkUser(10L));
        assertDoesNotThrow(() -> limiter.checkUser(10L));

        ServiceException ex = assertThrows(ServiceException.class, () -> limiter.checkUser(10L));
        assertEquals(ErrorCode.RATE_LIMITED, ex.getCode());

        // User khác có bucket độc lập
        assertDoesNotThrow(() -> limiter.checkUser(20L));

        // Qua cửa sổ 60 giây sẽ được phép gọi lại
        clock.advanceSeconds(61);
        assertDoesNotThrow(() -> limiter.checkUser(10L));
    }
}
