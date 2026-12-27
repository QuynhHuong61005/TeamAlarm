package com.mycompany.teamalarm.recurrence;

import static org.junit.jupiter.api.Assertions.*;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecurrenceRuleTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void parseAndRoundTripCanonicalStrings() {
        RecurrenceRule r1 = RecurrenceRule.parse("FREQ=WEEKLY;INTERVAL=2;BYDAY=FR,MO,WE;COUNT=6");
        assertEquals(RecurrenceFrequency.WEEKLY, r1.getFreq());
        assertEquals(2, r1.getInterval());
        assertEquals(List.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), r1.getByDays());
        assertEquals(6, r1.getCount());
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR;COUNT=6", r1.toRruleString());

        RecurrenceRule r2 = RecurrenceRule.parse("RRULE:FREQ=DAILY;INTERVAL=1;UNTIL=2026-12-31T23:59:59+07:00");
        assertEquals("FREQ=DAILY;UNTIL=2026-12-31T23:59:59+07:00", r2.toRruleString());
    }

    @Test
    void rejectInvalidRules() {
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse(""));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("INTERVAL=2"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=HOURLY"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=DAILY;INTERVAL=0"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=DAILY;INTERVAL=366"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=WEEKLY;BYDAY=XX"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=DAILY;COUNT=0"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=DAILY;COUNT=501"));
        assertThrows(IllegalArgumentException.class,
                () -> RecurrenceRule.parse("FREQ=DAILY;COUNT=3;UNTIL=2026-12-31T00:00:00+07:00"));
        assertThrows(IllegalArgumentException.class, () -> RecurrenceRule.parse("FREQ=DAILY;UNTIL=not-a-date"));
    }

    @Test
    void expandDailyWithCountAndInfiniteWindow() {
        OffsetDateTime start = OffsetDateTime.parse("2026-12-01T09:00:00+07:00");
        Duration dur = Duration.ofHours(1);

        RecurrenceRule limited = RecurrenceRule.parse("FREQ=DAILY;COUNT=3");
        List<RecurrenceRule.Occurrence> occs = limited.expandOccurrences(
                start, dur, VN,
                OffsetDateTime.parse("2026-12-01T00:00:00+07:00"),
                OffsetDateTime.parse("2026-12-10T00:00:00+07:00"),
                50);
        assertEquals(3, occs.size());
        assertEquals(OffsetDateTime.parse("2026-12-03T09:00:00+07:00"), occs.get(2).start());
        assertEquals(OffsetDateTime.parse("2026-12-03T10:00:00+07:00"),
                limited.computeLastOccurrenceEnd(start, dur, VN));

        RecurrenceRule infinite = RecurrenceRule.parse("FREQ=DAILY;INTERVAL=2");
        assertNull(infinite.computeLastOccurrenceEnd(start, dur, VN));
        List<RecurrenceRule.Occurrence> win = infinite.expandOccurrences(
                start, dur, VN,
                OffsetDateTime.parse("2026-12-05T00:00:00+07:00"),
                OffsetDateTime.parse("2026-12-10T00:00:00+07:00"),
                50);
        assertEquals(3, win.size());
        assertEquals(OffsetDateTime.parse("2026-12-05T09:00:00+07:00"), win.get(0).start());
        assertEquals(OffsetDateTime.parse("2026-12-07T09:00:00+07:00"), win.get(1).start());
        assertEquals(OffsetDateTime.parse("2026-12-09T09:00:00+07:00"), win.get(2).start());
    }

    @Test
    void expandWeeklyByDayRespectsStartAndOrder() {
        // 2026-12-02 is Wednesday
        OffsetDateTime start = OffsetDateTime.parse("2026-12-02T14:00:00+07:00");
        RecurrenceRule rule = RecurrenceRule.parse("FREQ=WEEKLY;BYDAY=MO,WE,FR;COUNT=4");

        List<RecurrenceRule.Occurrence> occs = rule.expandOccurrences(
                start, Duration.ofMinutes(45), VN,
                OffsetDateTime.parse("2026-12-01T00:00:00+07:00"),
                OffsetDateTime.parse("2026-12-20T00:00:00+07:00"),
                50);

        assertEquals(4, occs.size());
        assertEquals(OffsetDateTime.parse("2026-12-02T14:00:00+07:00"), occs.get(0).start()); // Wed
        assertEquals(OffsetDateTime.parse("2026-12-04T14:00:00+07:00"), occs.get(1).start()); // Fri
        assertEquals(OffsetDateTime.parse("2026-12-07T14:00:00+07:00"), occs.get(2).start()); // Mon
        assertEquals(OffsetDateTime.parse("2026-12-09T14:00:00+07:00"), occs.get(3).start()); // Wed
    }

    @Test
    void expandMonthlyClampsEndOfMonthAndReturnsTo31st() {
        OffsetDateTime start = OffsetDateTime.parse("2026-01-31T08:30:00+07:00");
        RecurrenceRule rule = RecurrenceRule.parse("FREQ=MONTHLY;COUNT=4");

        List<RecurrenceRule.Occurrence> occs = rule.expandOccurrences(
                start, Duration.ofHours(1), VN,
                OffsetDateTime.parse("2026-01-01T00:00:00+07:00"),
                OffsetDateTime.parse("2026-06-01T00:00:00+07:00"),
                20);

        assertEquals(4, occs.size());
        assertEquals(OffsetDateTime.parse("2026-01-31T08:30:00+07:00"), occs.get(0).start());
        assertEquals(OffsetDateTime.parse("2026-02-28T08:30:00+07:00"), occs.get(1).start());
        assertEquals(OffsetDateTime.parse("2026-03-31T08:30:00+07:00"), occs.get(2).start());
        assertEquals(OffsetDateTime.parse("2026-04-30T08:30:00+07:00"), occs.get(3).start());
    }

    @Test
    void expandYearlyRespectsUntil() {
        OffsetDateTime start = OffsetDateTime.parse("2026-05-10T10:00:00+07:00");
        RecurrenceRule rule = RecurrenceRule.parse("FREQ=YEARLY;UNTIL=2028-05-10T10:00:00+07:00");

        List<RecurrenceRule.Occurrence> occs = rule.expandOccurrences(
                start, Duration.ofHours(2), VN,
                OffsetDateTime.parse("2026-01-01T00:00:00+07:00"),
                OffsetDateTime.parse("2032-01-01T00:00:00+07:00"),
                20);

        assertEquals(3, occs.size());
        assertEquals(2028, occs.get(2).start().getYear());
    }

    @Test
    void countOccurrencesBeforeAndFindNextSkippingExceptions() {
        OffsetDateTime start = OffsetDateTime.parse("2026-12-01T09:00:00+07:00");
        RecurrenceRule rule = RecurrenceRule.parse("FREQ=DAILY;COUNT=5");

        int prefix = rule.countOccurrencesBefore(start, VN, OffsetDateTime.parse("2026-12-03T09:00:00+07:00"));
        assertEquals(2, prefix);

        Set<Instant> excluded = Set.of(
                OffsetDateTime.parse("2026-12-02T09:00:00+07:00").toInstant(),
                OffsetDateTime.parse("2026-12-03T09:00:00+07:00").toInstant()
        );
        Optional<RecurrenceRule.Occurrence> next = rule.findNextOccurrenceAfter(
                start,
                Duration.ofHours(1),
                VN,
                OffsetDateTime.parse("2026-12-01T09:00:00+07:00"),
                15,
                excluded);

        assertTrue(next.isPresent());
        assertEquals(OffsetDateTime.parse("2026-12-04T09:00:00+07:00"), next.get().start());
    }
}
