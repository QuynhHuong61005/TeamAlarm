package com.mycompany.teamalarm.util;

import com.mycompany.teamalarm.recurrence.RecurrenceRule;
import com.mycompany.teamalarm.service.ErrorCode;
import com.mycompany.teamalarm.service.ServiceException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ mã hóa / giải mã chuẩn iCalendar (.ics - RFC 5545) thuần Java:
 * - Export: VCALENDAR, VEVENT, RRULE, EXDATE, VALARM, escaping & folding 75 ký tự, CRLF.
 * - Import: unfolding, unescaping, UTC/TZID/floating/DATE-only DTSTART/DTEND/DURATION, RRULE, VALARM.
 */
public final class IcsCodec {

    public static final int MAX_ICS_BYTES = 2 * 1024 * 1024;
    public static final int MAX_IMPORT_EVENTS = 200;

    private static final DateTimeFormatter UTC_DT_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter LOCAL_DT_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final DateTimeFormatter DATE_ONLY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Pattern ALARM_TRIGGER_PATTERN = Pattern.compile("^(-)?P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$");

    public record ExportEventItem(
            String uid,
            String title,
            String description,
            String location,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            boolean cancelled,
            String recurrenceRule,
            List<OffsetDateTime> exdates,
            List<Integer> remindBeforeMinutesList,
            String meetingUrl) {
        public ExportEventItem(
                String uid,
                String title,
                String description,
                String location,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                boolean cancelled,
                String recurrenceRule,
                List<OffsetDateTime> exdates,
                List<Integer> remindBeforeMinutesList) {
            this(uid, title, description, location, startTime, endTime, cancelled, recurrenceRule,
                    exdates, remindBeforeMinutesList, null);
        }
    }

    public record ParsedIcsEvent(
            String uid,
            String title,
            String description,
            String location,
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            String recurrenceRule,
            List<Integer> remindBeforeMinutesList,
            List<String> warnings,
            String meetingUrl) {
        public ParsedIcsEvent(
                String uid,
                String title,
                String description,
                String location,
                OffsetDateTime startTime,
                OffsetDateTime endTime,
                String recurrenceRule,
                List<Integer> remindBeforeMinutesList,
                List<String> warnings) {
            this(uid, title, description, location, startTime, endTime, recurrenceRule,
                    remindBeforeMinutesList, warnings, null);
        }
    }

    public record ParseResult(List<ParsedIcsEvent> events, List<String> warnings) {
    }

    private IcsCodec() {
    }

    public static String exportCalendar(String calendarName, List<ExportEventItem> items) {
        StringBuilder sb = new StringBuilder(1024);
        String nowStamp = UTC_DT_FMT.format(Instant.now());

        appendFoldedLine(sb, "BEGIN:VCALENDAR");
        appendFoldedLine(sb, "VERSION:2.0");
        appendFoldedLine(sb, "PRODID:-//TeamAlarm//Group Scheduler 2.2//EN");
        appendFoldedLine(sb, "CALSCALE:GREGORIAN");
        appendFoldedLine(sb, "METHOD:PUBLISH");
        if (calendarName != null && !calendarName.isBlank()) {
            appendFoldedLine(sb, "X-WR-CALNAME:" + escapeText(calendarName.trim()));
        }

        if (items != null) {
            for (ExportEventItem item : items) {
                if (item == null || item.startTime() == null || item.endTime() == null) {
                    continue;
                }
                appendFoldedLine(sb, "BEGIN:VEVENT");
                appendFoldedLine(sb, "UID:" + sanitizeUid(item.uid()));
                appendFoldedLine(sb, "DTSTAMP:" + nowStamp);
                appendFoldedLine(sb, "DTSTART:" + UTC_DT_FMT.format(item.startTime().toInstant()));
                appendFoldedLine(sb, "DTEND:" + UTC_DT_FMT.format(item.endTime().toInstant()));
                appendFoldedLine(sb, "SUMMARY:" + escapeText(nonBlank(item.title(), "Sự kiện")));
                if (item.description() != null && !item.description().isBlank()) {
                    appendFoldedLine(sb, "DESCRIPTION:" + escapeText(item.description()));
                }
                if (item.location() != null && !item.location().isBlank()) {
                    appendFoldedLine(sb, "LOCATION:" + escapeText(item.location()));
                }
                if (item.meetingUrl() != null && !item.meetingUrl().isBlank()) {
                    appendFoldedLine(sb, "URL:" + item.meetingUrl().trim());
                }
                appendFoldedLine(sb, "STATUS:" + (item.cancelled() ? "CANCELLED" : "CONFIRMED"));
                if (item.recurrenceRule() != null && !item.recurrenceRule().isBlank()) {
                    String rrule = item.recurrenceRule().trim();
                    if (rrule.toUpperCase(Locale.ROOT).startsWith("RRULE:")) {
                        rrule = rrule.substring(6).trim();
                    }
                    appendFoldedLine(sb, "RRULE:" + rrule);
                }
                if (item.exdates() != null && !item.exdates().isEmpty()) {
                    for (OffsetDateTime ex : item.exdates()) {
                        if (ex != null) {
                            appendFoldedLine(sb, "EXDATE:" + UTC_DT_FMT.format(ex.toInstant()));
                        }
                    }
                }
                if (item.remindBeforeMinutesList() != null) {
                    for (Integer mins : item.remindBeforeMinutesList()) {
                        if (mins == null || mins < 0) {
                            continue;
                        }
                        appendFoldedLine(sb, "BEGIN:VALARM");
                        appendFoldedLine(sb, "ACTION:DISPLAY");
                        appendFoldedLine(sb, "DESCRIPTION:" + escapeText("Nhắc lịch: " + nonBlank(item.title(), "Sự kiện")));
                        appendFoldedLine(sb, "TRIGGER:-PT" + mins + "M");
                        appendFoldedLine(sb, "END:VALARM");
                    }
                }
                appendFoldedLine(sb, "END:VEVENT");
            }
        }

        appendFoldedLine(sb, "END:VCALENDAR");
        return sb.toString();
    }

    public static ParseResult parseIcs(byte[] rawBytes, ZoneId defaultZone) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tệp .ics không được rỗng");
        }
        if (rawBytes.length > MAX_ICS_BYTES) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR, "Tệp .ics vượt quá giới hạn 2 MB");
        }
        String text = new String(rawBytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (!text.toUpperCase(Locale.ROOT).contains("BEGIN:VCALENDAR")
                || !text.toUpperCase(Locale.ROOT).contains("BEGIN:VEVENT")) {
            throw new ServiceException(ErrorCode.VALIDATION_ERROR,
                    "Tệp không đúng định dạng iCalendar (.ics) hoặc không chứa sự kiện nào.");
        }

        ZoneId zone = (defaultZone != null) ? defaultZone : ZoneId.of("Asia/Ho_Chi_Minh");
        List<String> lines = unfoldLines(text);
        List<ParsedIcsEvent> events = new ArrayList<>();
        List<String> globalWarnings = new ArrayList<>();

        boolean inEvent = false;
        boolean inAlarm = false;
        String uid = null;
        String title = null;
        String description = null;
        String location = null;
        String urlProp = null;
        String gConfProp = null;
        OffsetDateTime startTime = null;
        OffsetDateTime endTime = null;
        Duration duration = null;
        String rrule = null;
        boolean cancelled = false;
        List<Integer> reminders = new ArrayList<>();
        List<String> eventWarnings = new ArrayList<>();

        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.equals("BEGIN:VEVENT")) {
                inEvent = true;
                inAlarm = false;
                uid = null;
                title = null;
                description = null;
                location = null;
                urlProp = null;
                gConfProp = null;
                startTime = null;
                endTime = null;
                duration = null;
                rrule = null;
                cancelled = false;
                reminders = new ArrayList<>();
                eventWarnings = new ArrayList<>();
                continue;
            }
            if (upper.equals("END:VEVENT")) {
                if (inEvent) {
                    inEvent = false;
                    inAlarm = false;
                    if (cancelled) {
                        continue;
                    }
                    if (startTime == null) {
                        globalWarnings.add("Bỏ qua 1 sự kiện thiếu DTSTART: " + nonBlank(title, "(không tên)"));
                        continue;
                    }
                    if (endTime == null) {
                        endTime = (duration != null && !duration.isNegative() && !duration.isZero())
                                ? startTime.plus(duration)
                                : startTime.plusHours(1);
                    }
                    if (!endTime.isAfter(startTime)) {
                        endTime = startTime.plusHours(1);
                        eventWarnings.add("Giờ kết thúc không hợp lệ, tự động đặt thời lượng 1 giờ.");
                    }
                    if (events.size() >= MAX_IMPORT_EVENTS) {
                        globalWarnings.add("Tệp vượt quá " + MAX_IMPORT_EVENTS + " sự kiện — chỉ nhập " + MAX_IMPORT_EVENTS + " sự kiện đầu.");
                        break;
                    }
                    String cleanTitle = truncate(nonBlank(title, "Sự kiện nhập từ .ics"), 150);
                    String cleanLocation = (location != null && !location.isBlank()) ? truncate(location.trim(), 150) : null;
                    String cleanDesc = (description != null && !description.isBlank()) ? description.trim() : null;
                    String rawMeetingUrl = (urlProp != null && !urlProp.isBlank())
                            ? urlProp.trim()
                            : ((gConfProp != null && !gConfProp.isBlank()) ? gConfProp.trim() : null);
                    String cleanMeetingUrl = null;
                    if (rawMeetingUrl != null) {
                        cleanMeetingUrl = MeetingUrlValidator.tryNormalizeOrNull(rawMeetingUrl);
                        if (cleanMeetingUrl == null) {
                            eventWarnings.add("Bỏ qua đường dẫn họp không hợp lệ hoặc không an toàn trong tệp .ics.");
                        }
                    }
                    events.add(new ParsedIcsEvent(
                            uid, cleanTitle, cleanDesc, cleanLocation,
                            startTime, endTime, rrule, List.copyOf(reminders), List.copyOf(eventWarnings),
                            cleanMeetingUrl));
                }
                continue;
            }
            if (!inEvent) {
                continue;
            }
            if (upper.equals("BEGIN:VALARM")) {
                inAlarm = true;
                continue;
            }
            if (upper.equals("END:VALARM")) {
                inAlarm = false;
                continue;
            }

            int colon = findUnquotedColon(line);
            if (colon <= 0) {
                continue;
            }
            String propHead = line.substring(0, colon);
            String value = line.substring(colon + 1);
            String[] headParts = propHead.split(";");
            String propName = headParts[0].trim().toUpperCase(Locale.ROOT);

            if (inAlarm) {
                if ("TRIGGER".equals(propName)) {
                    Integer mins = parseAlarmTriggerMinutes(value.trim());
                    if (mins != null && mins >= 0 && mins <= 43_200 && !reminders.contains(mins) && reminders.size() < 5) {
                        reminders.add(mins);
                    }
                }
                continue;
            }

            switch (propName) {
                case "UID" -> uid = value.trim();
                case "SUMMARY" -> title = unescapeText(value);
                case "DESCRIPTION" -> description = unescapeText(value);
                case "LOCATION" -> location = unescapeText(value);
                case "URL" -> urlProp = value.trim();
                case "X-GOOGLE-CONFERENCE" -> gConfProp = value.trim();
                case "STATUS" -> cancelled = "CANCELLED".equalsIgnoreCase(value.trim());
                case "DTSTART" -> startTime = parseDateTimeProperty(headParts, value.trim(), zone);
                case "DTEND" -> endTime = parseDateTimeProperty(headParts, value.trim(), zone);
                case "DURATION" -> duration = parseDuration(value.trim());
                case "RRULE" -> {
                    String normalized = normalizeImportedRrule(value.trim(), eventWarnings);
                    if (normalized != null) {
                        rrule = normalized;
                    }
                }
                default -> {
                    // ignore other properties
                }
            }
        }

        return new ParseResult(events, globalWarnings);
    }

    private static List<String> unfoldLines(String raw) {
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] split = normalized.split("\n");
        List<String> out = new ArrayList<>(split.length);
        for (String line : split) {
            if (!out.isEmpty() && (line.startsWith(" ") || line.startsWith("\t"))) {
                int last = out.size() - 1;
                out.set(last, out.get(last) + line.substring(1));
            } else {
                out.add(line);
            }
        }
        return out;
    }

    private static void appendFoldedLine(StringBuilder sb, String line) {
        int maxLen = 75;
        int idx = 0;
        boolean first = true;
        while (idx < line.length()) {
            int take = first ? maxLen : (maxLen - 1);
            int end = Math.min(line.length(), idx + take);
            if (!first) {
                sb.append(' ');
            }
            sb.append(line, idx, end).append("\r\n");
            idx = end;
            first = false;
        }
        if (line.isEmpty()) {
            sb.append("\r\n");
        }
    }

    private static OffsetDateTime parseDateTimeProperty(String[] headParts, String value, ZoneId defaultZone) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String tzid = null;
        boolean isDateOnly = false;
        for (int i = 1; i < headParts.length; i++) {
            String param = headParts[i].trim();
            int eq = param.indexOf('=');
            if (eq > 0) {
                String k = param.substring(0, eq).trim().toUpperCase(Locale.ROOT);
                String v = param.substring(eq + 1).trim();
                if ("TZID".equals(k)) {
                    tzid = v.replace("\"", "");
                } else if ("VALUE".equals(k) && "DATE".equalsIgnoreCase(v)) {
                    isDateOnly = true;
                }
            }
        }
        ZoneId zone = defaultZone;
        if (tzid != null && !tzid.isBlank()) {
            try {
                zone = ZoneId.of(tzid);
            } catch (DateTimeException ignored) {
                zone = defaultZone;
            }
        }
        try {
            if (isDateOnly || value.matches("^\\d{8}$")) {
                LocalDate d = LocalDate.parse(value, DATE_ONLY_FMT);
                return d.atStartOfDay(zone).toOffsetDateTime();
            }
            if (value.endsWith("Z")) {
                LocalDateTime ldt = LocalDateTime.parse(value.substring(0, value.length() - 1),
                        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"));
                return ldt.atOffset(ZoneOffset.UTC).atZoneSameInstant(defaultZone).toOffsetDateTime();
            }
            LocalDateTime ldt = LocalDateTime.parse(value, LOCAL_DT_FMT);
            return ldt.atZone(zone).toOffsetDateTime();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Duration parseDuration(String raw) {
        try {
            return Duration.parse(raw);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Integer parseAlarmTriggerMinutes(String raw) {
        Matcher m = ALARM_TRIGGER_PATTERN.matcher(raw.toUpperCase(Locale.ROOT));
        if (!m.matches()) {
            return null;
        }
        long days = m.group(2) != null ? Long.parseLong(m.group(2)) : 0;
        long hours = m.group(3) != null ? Long.parseLong(m.group(3)) : 0;
        long mins = m.group(4) != null ? Long.parseLong(m.group(4)) : 0;
        long secs = m.group(5) != null ? Long.parseLong(m.group(5)) : 0;
        long totalMins = days * 1440 + hours * 60 + mins + (secs > 0 ? 1 : 0);
        return (int) Math.min(Integer.MAX_VALUE, totalMins);
    }

    private static String normalizeImportedRrule(String raw, List<String> warnings) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        // Loại bỏ các tham số mở rộng chưa hỗ trợ như WKST, BYMONTH, BYSETPOS
        List<String> kept = new ArrayList<>();
        for (String part : raw.split(";")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            String k = trimmed.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            if (k.equals("FREQ") || k.equals("INTERVAL") || k.equals("BYDAY") || k.equals("COUNT") || k.equals("UNTIL")) {
                kept.add(trimmed);
            }
        }
        String cleaned = String.join(";", kept);
        if (cleaned.isEmpty()) {
            return null;
        }
        try {
            RecurrenceRule rule = RecurrenceRule.parse(cleaned);
            return rule.toRruleString();
        } catch (IllegalArgumentException e) {
            warnings.add("Quy tắc lặp RRULE chưa được hỗ trợ đầy đủ, đã giữ như sự kiện đơn.");
            return null;
        }
    }

    private static int findUnquotedColon(String line) {
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ':' && !inQuotes) {
                return i;
            }
        }
        return -1;
    }

    private static String escapeText(String raw) {
        return raw.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n")
                .replace("\r", "\\n");
    }

    private static String unescapeText(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char next = raw.charAt(i + 1);
                switch (next) {
                    case 'n', 'N' -> sb.append('\n');
                    case ',' -> sb.append(',');
                    case ';' -> sb.append(';');
                    case '\\' -> sb.append('\\');
                    default -> sb.append(next);
                }
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String sanitizeUid(String uid) {
        if (uid == null || uid.isBlank()) {
            return "teamalarm-" + System.nanoTime() + "@teamalarm.local";
        }
        return uid.replaceAll("[\\r\\n\\s]+", "-");
    }

    private static String nonBlank(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s.trim();
    }

    private static String truncate(String s, int max) {
        return (s.length() <= max) ? s : s.substring(0, max);
    }
}
