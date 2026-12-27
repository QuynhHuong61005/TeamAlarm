package com.mycompany.teamalarm.recurrence;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bộ xử lý quy tắc lặp lại sự kiện thuần Java (tập con RFC-5545 RRULE):
 * FREQ=DAILY|WEEKLY|MONTHLY|YEARLY;INTERVAL=1..365;BYDAY=MO,TU,...;COUNT=1..500 | UNTIL=ISO-8601.
 */
public final class RecurrenceRule {

    public static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";
    public static final int MIN_INTERVAL = 1;
    public static final int MAX_INTERVAL = 365;
    public static final int MIN_COUNT = 1;
    public static final int MAX_COUNT = 500;
    private static final int SAFETY_ITERATION_CAP = 100_000;
    private static final int SEARCH_ITERATION_CAP = 10_000;

    private static final Map<String, DayOfWeek> TOKEN_TO_DAY = Map.of(
            "MO", DayOfWeek.MONDAY,
            "TU", DayOfWeek.TUESDAY,
            "WE", DayOfWeek.WEDNESDAY,
            "TH", DayOfWeek.THURSDAY,
            "FR", DayOfWeek.FRIDAY,
            "SA", DayOfWeek.SATURDAY,
            "SU", DayOfWeek.SUNDAY
    );

    private static final Map<DayOfWeek, String> DAY_TO_TOKEN = Map.of(
            DayOfWeek.MONDAY, "MO",
            DayOfWeek.TUESDAY, "TU",
            DayOfWeek.WEDNESDAY, "WE",
            DayOfWeek.THURSDAY, "TH",
            DayOfWeek.FRIDAY, "FR",
            DayOfWeek.SATURDAY, "SA",
            DayOfWeek.SUNDAY, "SU"
    );

    public record Occurrence(OffsetDateTime start, OffsetDateTime end) {
    }

    private final RecurrenceFrequency freq;
    private final int interval;
    private final List<DayOfWeek> byDays;
    private final Integer count;
    private final OffsetDateTime until;

    public RecurrenceRule(
            RecurrenceFrequency freq,
            int interval,
            List<DayOfWeek> byDays,
            Integer count,
            OffsetDateTime until) {
        if (freq == null) {
            throw new IllegalArgumentException("Quy tắc lặp thiếu tần suất FREQ");
        }
        if (interval < MIN_INTERVAL || interval > MAX_INTERVAL) {
            throw new IllegalArgumentException("Khoảng cách lặp INTERVAL phải nằm trong khoảng 1..365");
        }
        if (count != null && until != null) {
            throw new IllegalArgumentException("Không thể dùng đồng thời cả COUNT và UNTIL trong cùng quy tắc lặp");
        }
        if (count != null && (count < MIN_COUNT || count > MAX_COUNT)) {
            throw new IllegalArgumentException("Số lần lặp COUNT phải nằm trong khoảng 1..500");
        }

        List<DayOfWeek> normalizedDays = List.of();
        if (byDays != null && !byDays.isEmpty()) {
            Set<DayOfWeek> unique = new LinkedHashSet<>(byDays);
            List<DayOfWeek> sorted = new ArrayList<>(unique);
            sorted.sort(Comparator.comparingInt(DayOfWeek::getValue));
            normalizedDays = List.copyOf(sorted);
        }

        this.freq = freq;
        this.interval = interval;
        this.byDays = normalizedDays;
        this.count = count;
        this.until = until;
    }

    public static RecurrenceRule parse(String rawRrule) {
        if (rawRrule == null || rawRrule.isBlank()) {
            throw new IllegalArgumentException("Quy tắc lặp không được để trống");
        }
        String cleaned = rawRrule.trim();
        if (cleaned.toUpperCase(Locale.ROOT).startsWith("RRULE:")) {
            cleaned = cleaned.substring(6).trim();
        }
        RecurrenceFrequency freq = null;
        int interval = 1;
        List<DayOfWeek> byDays = new ArrayList<>();
        Integer count = null;
        OffsetDateTime until = null;

        for (String part : cleaned.split(";")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            int eq = token.indexOf('=');
            if (eq <= 0 || eq == token.length() - 1) {
                throw new IllegalArgumentException("Cú pháp quy tắc lặp không hợp lệ tại: " + token);
            }
            String key = token.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            String val = token.substring(eq + 1).trim();
            switch (key) {
                case "FREQ" -> {
                    try {
                        freq = RecurrenceFrequency.valueOf(val.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException("Giá trị FREQ không hợp lệ: " + val);
                    }
                }
                case "INTERVAL" -> {
                    try {
                        interval = Integer.parseInt(val);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Giá trị INTERVAL phải là số nguyên: " + val);
                    }
                }
                case "BYDAY" -> {
                    for (String dayStr : val.split(",")) {
                        String dayTok = dayStr.trim().toUpperCase(Locale.ROOT);
                        DayOfWeek dow = TOKEN_TO_DAY.get(dayTok);
                        if (dow == null) {
                            throw new IllegalArgumentException("Mã ngày trong tuần BYDAY không hợp lệ: " + dayStr);
                        }
                        byDays.add(dow);
                    }
                }
                case "COUNT" -> {
                    try {
                        count = Integer.parseInt(val);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Giá trị COUNT phải là số nguyên: " + val);
                    }
                }
                case "UNTIL" -> {
                    try {
                        until = OffsetDateTime.parse(val);
                    } catch (DateTimeParseException e) {
                        throw new IllegalArgumentException("Giá trị UNTIL phải theo chuẩn ISO-8601 có múi giờ: " + val);
                    }
                }
                default -> throw new IllegalArgumentException("Thuộc tính quy tắc lặp không được hỗ trợ: " + key);
            }
        }
        if (freq == null) {
            throw new IllegalArgumentException("Quy tắc lặp bắt buộc phải có FREQ");
        }
        return new RecurrenceRule(freq, interval, byDays, count, until);
    }

    public String toRruleString() {
        StringBuilder sb = new StringBuilder();
        sb.append("FREQ=").append(freq.name());
        if (interval > 1) {
            sb.append(";INTERVAL=").append(interval);
        }
        if (!byDays.isEmpty()) {
            String days = byDays.stream().map(DAY_TO_TOKEN::get).collect(Collectors.joining(","));
            sb.append(";BYDAY=").append(days);
        }
        if (count != null) {
            sb.append(";COUNT=").append(count);
        } else if (until != null) {
            sb.append(";UNTIL=").append(until.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        }
        return sb.toString();
    }

    public RecurrenceRule withUntil(OffsetDateTime newUntil) {
        return new RecurrenceRule(freq, interval, byDays, null, newUntil);
    }

    public RecurrenceRule withCount(Integer newCount) {
        return new RecurrenceRule(freq, interval, byDays, newCount, null);
    }

    public static ZoneId resolveZone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        try {
            return ZoneId.of(timezone.trim());
        } catch (DateTimeException e) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
    }

    /**
     * Tính mốc kết thúc của buổi lặp cuối cùng (phục vụ lưu cột recurrence_until để cắt truy vấn SQL).
     * Trả về null nếu chuỗi lặp vô hạn.
     */
    public OffsetDateTime computeLastOccurrenceEnd(OffsetDateTime seriesStart, Duration duration, ZoneId zone) {
        Objects.requireNonNull(seriesStart, "seriesStart");
        Duration safeDuration = (duration != null && !duration.isNegative()) ? duration : Duration.ZERO;
        ZoneId safeZone = (zone != null) ? zone : ZoneId.of(DEFAULT_TIMEZONE);

        if (until != null) {
            return until.plus(safeDuration);
        }
        if (count == null) {
            return null;
        }
        OffsetDateTime lastStart = seriesStart;
        int emitted = 0;
        for (OffsetDateTime occStart : generateStarts(seriesStart, safeZone, SAFETY_ITERATION_CAP)) {
            emitted++;
            lastStart = occStart;
            if (emitted >= count) {
                break;
            }
        }
        return lastStart.plus(safeDuration);
    }

    /**
     * Bung các buổi lặp giao với khoảng [rangeStart, rangeEnd).
     */
    public List<Occurrence> expandOccurrences(
            OffsetDateTime seriesStart,
            Duration duration,
            ZoneId zone,
            OffsetDateTime rangeStart,
            OffsetDateTime rangeEnd,
            int maxInstances) {
        Objects.requireNonNull(seriesStart, "seriesStart");
        Objects.requireNonNull(rangeStart, "rangeStart");
        Objects.requireNonNull(rangeEnd, "rangeEnd");
        if (!rangeEnd.isAfter(rangeStart) || maxInstances <= 0) {
            return List.of();
        }
        Duration safeDuration = (duration != null && !duration.isNegative()) ? duration : Duration.ZERO;
        ZoneId safeZone = (zone != null) ? zone : ZoneId.of(DEFAULT_TIMEZONE);

        List<Occurrence> results = new ArrayList<>();
        int emittedTotal = 0;

        for (OffsetDateTime occStart : generateStarts(seriesStart, safeZone, SAFETY_ITERATION_CAP)) {
            if (until != null && occStart.isAfter(until)) {
                break;
            }
            if (count != null && emittedTotal >= count) {
                break;
            }
            if (!occStart.isBefore(rangeEnd)) {
                break;
            }
            emittedTotal++;
            OffsetDateTime occEnd = occStart.plus(safeDuration);
            if (occEnd.isAfter(rangeStart)) {
                results.add(new Occurrence(occStart, occEnd));
                if (results.size() >= maxInstances) {
                    break;
                }
            }
        }
        return results;
    }

    /**
     * Đếm số buổi lặp xảy ra trước thời điểm splitStart (phục vụ tách chuỗi có COUNT).
     */
    public int countOccurrencesBefore(OffsetDateTime seriesStart, ZoneId zone, OffsetDateTime splitStart) {
        Objects.requireNonNull(seriesStart, "seriesStart");
        Objects.requireNonNull(splitStart, "splitStart");
        ZoneId safeZone = (zone != null) ? zone : ZoneId.of(DEFAULT_TIMEZONE);

        int emitted = 0;
        for (OffsetDateTime occStart : generateStarts(seriesStart, safeZone, SEARCH_ITERATION_CAP)) {
            if (until != null && occStart.isAfter(until)) {
                break;
            }
            if (count != null && emitted >= count) {
                break;
            }
            if (!occStart.isBefore(splitStart)) {
                break;
            }
            emitted++;
        }
        return emitted;
    }

    /**
     * Tìm buổi lặp kế tiếp chưa bị ngoại lệ (excludedInstanceStarts) có mốc nhắc nhở nằm sau minRemindBaseTime.
     */
    public Optional<Occurrence> findNextOccurrenceAfter(
            OffsetDateTime seriesStart,
            Duration duration,
            ZoneId zone,
            OffsetDateTime minRemindBaseTime,
            int remindBeforeMinutes,
            Set<Instant> excludedInstanceStarts) {
        return findNextOccurrenceAfter(
                seriesStart, duration, zone, minRemindBaseTime, remindBeforeMinutes, excludedInstanceStarts, null);
    }

    public Optional<Occurrence> findNextOccurrenceAfter(
            OffsetDateTime seriesStart,
            Duration duration,
            ZoneId zone,
            OffsetDateTime minRemindBaseTime,
            int remindBeforeMinutes,
            Set<Instant> excludedInstanceStarts,
            OffsetDateTime strictlyAfterStart) {
        Objects.requireNonNull(seriesStart, "seriesStart");
        Objects.requireNonNull(minRemindBaseTime, "minRemindBaseTime");
        Duration safeDuration = (duration != null && !duration.isNegative()) ? duration : Duration.ZERO;
        ZoneId safeZone = (zone != null) ? zone : ZoneId.of(DEFAULT_TIMEZONE);
        Set<Instant> excluded = (excludedInstanceStarts != null) ? excludedInstanceStarts : Set.of();

        int emitted = 0;
        for (OffsetDateTime occStart : generateStarts(seriesStart, safeZone, SEARCH_ITERATION_CAP)) {
            if (until != null && occStart.isAfter(until)) {
                break;
            }
            if (count != null && emitted >= count) {
                break;
            }
            emitted++;

            if (strictlyAfterStart != null && !occStart.isAfter(strictlyAfterStart)) {
                continue;
            }
            if (excluded.contains(occStart.toInstant())) {
                continue;
            }
            OffsetDateTime remindAt = occStart.minusMinutes(Math.max(0, remindBeforeMinutes));
            if (remindAt.isAfter(minRemindBaseTime)) {
                return Optional.of(new Occurrence(occStart, occStart.plus(safeDuration)));
            }
        }
        return Optional.empty();
    }

    private Iterable<OffsetDateTime> generateStarts(OffsetDateTime seriesStart, ZoneId zone, int maxSteps) {
        return () -> new java.util.Iterator<>() {
            private final ZonedDateTime startZdt = seriesStart.atZoneSameInstant(zone);
            private final ZonedDateTime mondayZdt = startZdt.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            private final List<DayOfWeek> weeklyDays = byDays.isEmpty()
                    ? List.of(startZdt.getDayOfWeek())
                    : byDays;
            private long step = 0;
            private int dayIdx = 0;
            private int yielded = 0;
            private OffsetDateTime next = advance();

            private OffsetDateTime advance() {
                while (yielded < maxSteps) {
                    OffsetDateTime candidate;
                    if (freq == RecurrenceFrequency.WEEKLY) {
                        if (dayIdx >= weeklyDays.size()) {
                            dayIdx = 0;
                            step++;
                        }
                        DayOfWeek dow = weeklyDays.get(dayIdx++);
                        ZonedDateTime weekBase = mondayZdt.plusWeeks(step * interval);
                        candidate = weekBase.plusDays(dow.getValue() - 1L).toOffsetDateTime();
                        if (candidate.isBefore(seriesStart)) {
                            continue;
                        }
                    } else {
                        long offset = step * interval;
                        step++;
                        candidate = switch (freq) {
                            case DAILY -> startZdt.plusDays(offset).toOffsetDateTime();
                            case MONTHLY -> startZdt.plusMonths(offset).toOffsetDateTime();
                            case YEARLY -> startZdt.plusYears(offset).toOffsetDateTime();
                            case WEEKLY -> throw new IllegalStateException("Unreachable");
                        };
                    }
                    yielded++;
                    return candidate;
                }
                return null;
            }

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public OffsetDateTime next() {
                OffsetDateTime current = next;
                next = advance();
                return current;
            }
        };
    }

    public RecurrenceFrequency getFreq() {
        return freq;
    }

    public int getInterval() {
        return interval;
    }

    public List<DayOfWeek> getByDays() {
        return byDays;
    }

    public Integer getCount() {
        return count;
    }

    public OffsetDateTime getUntil() {
        return until;
    }

    @Override
    public String toString() {
        return toRruleString();
    }
}
