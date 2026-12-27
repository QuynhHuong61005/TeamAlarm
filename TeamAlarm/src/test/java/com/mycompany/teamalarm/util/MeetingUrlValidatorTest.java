package com.mycompany.teamalarm.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import org.junit.jupiter.api.Test;

class MeetingUrlValidatorTest {

    @Test
    void acceptsValidHttpAndHttpsUrlsAndTrims() {
        assertEquals(
                "https://meet.google.com/abc-defg-hij",
                MeetingUrlValidator.normalizeAndValidate("  https://meet.google.com/abc-defg-hij  "));
        assertEquals(
                "http://localhost:3000/room/1",
                MeetingUrlValidator.normalizeAndValidate("http://localhost:3000/room/1"));
        assertEquals(
                "HTTPS://zoom.us/j/123456789?pwd=abc",
                MeetingUrlValidator.normalizeAndValidate("HTTPS://zoom.us/j/123456789?pwd=abc"));
    }

    @Test
    void returnsNullForNullOrBlank() {
        assertNull(MeetingUrlValidator.normalizeAndValidate(null));
        assertNull(MeetingUrlValidator.normalizeAndValidate(""));
        assertNull(MeetingUrlValidator.normalizeAndValidate("   \t  "));
    }

    @Test
    void rejectsUnsafeSchemesAndInvalidUrls() {
        String[] badUrls = {
            "javascript:alert(1)",
            "JAVASCRIPT:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "file:///etc/passwd",
            "vbscript:msgbox(1)",
            "meet.google.com/abc-defg-hij",
            "https:///no-host",
            "https://bad host with spaces.com"
        };
        for (String bad : badUrls) {
            ServiceException ex = assertThrows(
                    ServiceException.class,
                    () -> MeetingUrlValidator.normalizeAndValidate(bad),
                    "Expected rejection for: " + bad);
            assertEquals(ErrorCode.VALIDATION_ERROR, ex.getCode());
            assertNull(MeetingUrlValidator.tryNormalizeOrNull(bad));
        }
    }

    @Test
    void rejectsUrlsLongerThan2048Chars() {
        String tooLong = "https://meet.google.com/" + "a".repeat(MeetingUrlValidator.MAX_LENGTH);
        ServiceException ex = assertThrows(
                ServiceException.class,
                () -> MeetingUrlValidator.normalizeAndValidate(tooLong));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getCode());
    }

    @Test
    void resolveUpdatedUrlFollowsTriStateSemantics() {
        String existing = "https://meet.google.com/old-room";
        assertEquals(existing, MeetingUrlValidator.resolveUpdatedUrl(null, existing));
        assertNull(MeetingUrlValidator.resolveUpdatedUrl("", existing));
        assertNull(MeetingUrlValidator.resolveUpdatedUrl("   ", existing));
        assertEquals(
                "https://zoom.us/j/999",
                MeetingUrlValidator.resolveUpdatedUrl(" https://zoom.us/j/999 ", existing));
    }
}
