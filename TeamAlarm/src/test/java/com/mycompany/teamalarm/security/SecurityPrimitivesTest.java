package com.mycompany.teamalarm.security;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityPrimitivesTest {

    static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant start) {
            this.instant = start;
        }

        void advanceSeconds(long seconds) {
            this.instant = this.instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @Test
    void loginRateLimiterBlocks11thAttemptWithin60SecondsAndResetsAfterWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);

        for (int i = 0; i < 10; i++) {
            int idx = i;
            assertDoesNotThrow(() -> limiter.checkLogin("203.0.113.10", "user" + idx));
        }

        ServiceException ex = assertThrows(ServiceException.class,
                () -> limiter.checkLogin("203.0.113.10", "user_extra"));
        assertEquals(ErrorCode.RATE_LIMITED, ex.getCode());

        // Advance past 60s window
        clock.advanceSeconds(61);
        assertDoesNotThrow(() -> limiter.checkLogin("203.0.113.10", "user_extra"));
    }

    @Test
    void registerRateLimiterBlocks6thAttemptWithin10Minutes() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);

        for (int i = 0; i < 5; i++) {
            assertDoesNotThrow(() -> limiter.checkRegister("198.51.100.7"));
        }

        ServiceException ex = assertThrows(ServiceException.class,
                () -> limiter.checkRegister("198.51.100.7"));
        assertEquals(ErrorCode.RATE_LIMITED, ex.getCode());

        // Different IP is unaffected
        assertDoesNotThrow(() -> limiter.checkRegister("198.51.100.8"));

        clock.advanceSeconds(601);
        assertDoesNotThrow(() -> limiter.checkRegister("198.51.100.7"));
    }

    @Test
    void originValidatorAllowsExplicitWhitelistAndRejectsUnknown() {
        OriginValidator validator = new OriginValidator(
                List.of("https://teamalarm.app", "https://www.teamalarm.app"),
                true
        );

        assertTrue(validator.isAllowed("https://teamalarm.app", "teamalarm.app"));
        assertTrue(validator.isAllowed("https://www.teamalarm.app", "api.teamalarm.app"));
        assertFalse(validator.isAllowed("https://evil.example", "teamalarm.app"));
    }

    @Test
    void originValidatorAllowsSameOriginHostAndRejectsCrossOrigin() {
        OriginValidator validator = new OriginValidator(List.of(), true);

        assertTrue(validator.isAllowed("https://teamalarm.app", "teamalarm.app"));
        assertTrue(validator.isAllowed("https://teamalarm.app:443", "teamalarm.app"));
        assertTrue(validator.isAllowed("http://teamalarm.app:80", "teamalarm.app"));
        assertFalse(validator.isAllowed("https://evil.example", "teamalarm.app"));
        assertFalse(validator.isAllowed("http://localhost:5173", "teamalarm.app"));
        // Non-browser client without Origin header is allowed
        assertTrue(validator.isAllowed(null, "teamalarm.app"));
    }

    @Test
    void originValidatorAllowsDifferentLocalhostPortInDevOnly() {
        OriginValidator devValidator = new OriginValidator(List.of(), false);
        assertTrue(devValidator.isAllowed("http://localhost:5173", "localhost:8080"));
        assertTrue(devValidator.isAllowed("http://127.0.0.1:5173", "localhost:8080"));
        assertFalse(devValidator.isAllowed("https://evil.example", "localhost:8080"));

        OriginValidator prodValidator = new OriginValidator(List.of(), true);
        assertFalse(prodValidator.isAllowed("http://localhost:5173", "localhost:8080"));
    }

    @Test
    void forgotPasswordEnforcesCooldownAndWindowLimits() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);

        // 1st request allowed
        assertDoesNotThrow(() -> limiter.checkForgotPassword("203.0.113.50", "Alice@Example.com"));

        // Immediate retry blocked by 60s cooldown with retryAfterSeconds detail
        ServiceException cooldownEx = assertThrows(ServiceException.class,
                () -> limiter.checkForgotPassword("203.0.113.50", "alice@example.com"));
        assertEquals(ErrorCode.RATE_LIMITED, cooldownEx.getCode());
        assertNotNull(cooldownEx.getDetails());
        assertTrue(((Number) cooldownEx.getDetails().get("retryAfterSeconds")).longValue() > 0);

        // After 61s: 2nd and 3rd allowed
        clock.advanceSeconds(61);
        assertDoesNotThrow(() -> limiter.checkForgotPassword("203.0.113.50", "alice@example.com"));
        clock.advanceSeconds(61);
        assertDoesNotThrow(() -> limiter.checkForgotPassword("203.0.113.50", "alice@example.com"));

        // After 61s: 4th request for same account within 15 min blocked
        clock.advanceSeconds(61);
        ServiceException limitEx = assertThrows(ServiceException.class,
                () -> limiter.checkForgotPassword("203.0.113.51", "alice@example.com"));
        assertEquals(ErrorCode.RATE_LIMITED, limitEx.getCode());

        // After full 15 min window resets
        clock.advanceSeconds(901);
        assertDoesNotThrow(() -> limiter.checkForgotPassword("203.0.113.51", "alice@example.com"));
    }

    @Test
    void resetPasswordRateLimiterBlocks11thAttempt() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);

        for (int i = 0; i < 10; i++) {
            assertDoesNotThrow(() -> limiter.checkResetPassword("198.51.100.20", "bob@example.com"));
        }
        ServiceException ex = assertThrows(ServiceException.class,
                () -> limiter.checkResetPassword("198.51.100.20", "bob@example.com"));
        assertEquals(ErrorCode.RATE_LIMITED, ex.getCode());

        clock.advanceSeconds(901);
        assertDoesNotThrow(() -> limiter.checkResetPassword("198.51.100.20", "bob@example.com"));
    }

    private static void assertNotNull(Object obj) {
        org.junit.jupiter.api.Assertions.assertNotNull(obj);
    }
}
