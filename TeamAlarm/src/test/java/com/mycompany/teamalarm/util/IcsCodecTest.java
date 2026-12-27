package com.mycompany.teamalarm.util;

import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IcsCodecTest {

    @Test
    void exportAndImportRoundTripPreservesTitleDescriptionLocationRruleAndValarm() {
        IcsCodec.ExportEventItem ev = new IcsCodec.ExportEventItem(
                "teamalarm-event-101@teamalarm.local",
                "Họp Sprint, Review; Q1",
                "Dòng 1\nDòng 2, kiểm thử RFC 5545",
                "Phòng A302",
                OffsetDateTime.parse("2026-12-28T09:00:00+07:00"),
                OffsetDateTime.parse("2026-12-28T10:30:00+07:00"),
                false,
                "FREQ=WEEKLY;INTERVAL=1;BYDAY=MO,WE;COUNT=4",
                List.of(OffsetDateTime.parse("2026-12-30T09:00:00+07:00")),
                List.of(15, 60));

        String ics = IcsCodec.exportCalendar("TeamAlarm Demo", List.of(ev));
        assertTrue(ics.contains("BEGIN:VCALENDAR\r\n"));
        assertTrue(ics.contains("BEGIN:VEVENT\r\n"));
        assertTrue(ics.contains("RRULE:FREQ=WEEKLY;INTERVAL=1;BYDAY=MO,WE;COUNT=4\r\n"));
        assertTrue(ics.contains("TRIGGER:-PT15M\r\n"));
        assertTrue(ics.contains("TRIGGER:-PT60M\r\n"));

        IcsCodec.ParseResult parsed = IcsCodec.parseIcs(
                ics.getBytes(StandardCharsets.UTF_8), ZoneId.of("Asia/Ho_Chi_Minh"));
        assertEquals(1, parsed.events().size());
        IcsCodec.ParsedIcsEvent p = parsed.events().get(0);
        assertEquals("Họp Sprint, Review; Q1", p.title());
        assertEquals("Dòng 1\nDòng 2, kiểm thử RFC 5545", p.description());
        assertEquals("Phòng A302", p.location());
        assertEquals(OffsetDateTime.parse("2026-12-28T09:00:00+07:00").toInstant(), p.startTime().toInstant());
        assertEquals(OffsetDateTime.parse("2026-12-28T10:30:00+07:00").toInstant(), p.endTime().toInstant());
        assertEquals("FREQ=WEEKLY;BYDAY=MO,WE;COUNT=4", p.recurrenceRule());
        assertEquals(List.of(15, 60), p.remindBeforeMinutesList());
    }

    @Test
    void importSupportsTzidDateOnlyDurationAndFoldedLines() {
        String sample = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:ext-1
                SUMMARY:Workshop rất dài cần
                  nối dòng tự động
                DTSTART;TZID=Asia/Ho_Chi_Minh:20261229T140000
                DURATION:PT1H30M
                BEGIN:VALARM
                ACTION:DISPLAY
                TRIGGER:-PT1H
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:ext-2
                SUMMARY:Nghỉ lễ
                DTSTART;VALUE=DATE:20270101
                DTEND;VALUE=DATE:20270102
                END:VEVENT
                END:VCALENDAR
                """;
        IcsCodec.ParseResult parsed = IcsCodec.parseIcs(
                sample.getBytes(StandardCharsets.UTF_8), ZoneId.of("Asia/Ho_Chi_Minh"));
        assertEquals(2, parsed.events().size());
        assertEquals("Workshop rất dài cần nối dòng tự động", parsed.events().get(0).title());
        assertEquals(OffsetDateTime.parse("2026-12-29T15:30:00+07:00").toInstant(),
                parsed.events().get(0).endTime().toInstant());
        assertEquals(List.of(60), parsed.events().get(0).remindBeforeMinutesList());
        assertEquals("Nghỉ lễ", parsed.events().get(1).title());
    }

    @Test
    void importRejectsInvalidOrOversizedFiles() {
        ServiceException bad = assertThrows(ServiceException.class,
                () -> IcsCodec.parseIcs("not a calendar".getBytes(StandardCharsets.UTF_8), ZoneId.of("UTC")));
        assertEquals(ErrorCode.VALIDATION_ERROR, bad.getCode());

        byte[] big = new byte[IcsCodec.MAX_ICS_BYTES + 1];
        ServiceException tooBig = assertThrows(ServiceException.class,
                () -> IcsCodec.parseIcs(big, ZoneId.of("UTC")));
        assertEquals(ErrorCode.VALIDATION_ERROR, tooBig.getCode());
    }

    @Test
    void exportAndImportSupportsMeetingUrlAndGoogleConferenceFallback() {
        String meetUrl = "https://meet.google.com/abc-defg-hij";
        IcsCodec.ExportEventItem ev = new IcsCodec.ExportEventItem(
                "teamalarm-event-202@teamalarm.local",
                "Họp Online",
                "Có link họp",
                "Online",
                OffsetDateTime.parse("2026-12-28T10:00:00+07:00"),
                OffsetDateTime.parse("2026-12-28T11:00:00+07:00"),
                false,
                null,
                List.of(),
                List.of(10),
                meetUrl);

        String ics = IcsCodec.exportCalendar("TeamAlarm", List.of(ev));
        assertTrue(ics.contains("URL:" + meetUrl + "\r\n"));

        IcsCodec.ParseResult roundTrip = IcsCodec.parseIcs(
                ics.getBytes(StandardCharsets.UTF_8), ZoneId.of("Asia/Ho_Chi_Minh"));
        assertEquals(meetUrl, roundTrip.events().get(0).meetingUrl());

        String ext = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:ext-meet
                SUMMARY:Google Meet Event
                DTSTART:20261229T020000Z
                DTEND:20261229T030000Z
                X-GOOGLE-CONFERENCE:https://meet.google.com/xyz-uvwx-rst
                END:VEVENT
                BEGIN:VEVENT
                UID:ext-bad
                SUMMARY:Unsafe URL Event
                DTSTART:20261229T040000Z
                DTEND:20261229T050000Z
                URL:javascript:alert(1)
                END:VEVENT
                END:VCALENDAR
                """;
        IcsCodec.ParseResult parsed = IcsCodec.parseIcs(
                ext.getBytes(StandardCharsets.UTF_8), ZoneId.of("UTC"));
        assertEquals(2, parsed.events().size());
        assertEquals("https://meet.google.com/xyz-uvwx-rst", parsed.events().get(0).meetingUrl());
        assertEquals(null, parsed.events().get(1).meetingUrl());
        assertTrue(!parsed.events().get(1).warnings().isEmpty());
    }
}
