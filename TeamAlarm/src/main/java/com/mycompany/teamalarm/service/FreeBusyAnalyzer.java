package com.mycompany.teamalarm.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Bộ phân tích khung giờ trống/bận thuần Java (không phụ thuộc CSDL).
 * Hỗ trợ tìm các khung giờ rảnh cho cả nhóm và xếp hạng phương án tối ưu.
 */
public final class FreeBusyAnalyzer {

    public static final String LEVEL_BUSY = "BUSY";
    public static final String LEVEL_TENTATIVE = "TENTATIVE";

    public record BusyBlock(
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            String busyLevel,
            String title,
            boolean privateEvent,
            Long eventId,
            String groupName) {
    }

    public record MemberBusyData(
            Long userId,
            String username,
            String fullName,
            String roleCode,
            String avatarUrl,
            List<BusyBlock> blocks) {
        public MemberBusyData(
                Long userId,
                String username,
                String fullName,
                String roleCode,
                List<BusyBlock> blocks) {
            this(userId, username, fullName, roleCode, null, blocks);
        }
    }

    public record SuggestedSlot(
            OffsetDateTime startTime,
            OffsetDateTime endTime,
            int freeMemberCount,
            int totalMemberCount,
            int tentativeMemberCount,
            boolean allFree) {
    }

    private FreeBusyAnalyzer() {
    }

    public static boolean overlaps(
            OffsetDateTime aStart, OffsetDateTime aEnd,
            OffsetDateTime bStart, OffsetDateTime bEnd) {
        return aStart.isBefore(bEnd) && aEnd.isAfter(bStart);
    }

    public static List<SuggestedSlot> findSuggestedSlots(
            List<MemberBusyData> members,
            OffsetDateTime from,
            OffsetDateTime to,
            int durationMinutes,
            int workDayStartHour,
            int workDayEndHour,
            ZoneId zone,
            OffsetDateTime now,
            int maxSuggestions) {
        if (members == null || members.isEmpty() || !to.isAfter(from) || maxSuggestions <= 0) {
            return List.of();
        }
        int safeDuration = Math.max(15, Math.min(480, durationMinutes));
        int stepMinutes = (safeDuration < 30) ? 15 : 30;
        int totalMembers = members.size();

        List<SuggestedSlot> allFreeSlots = new ArrayList<>();
        List<SuggestedSlot> compromiseSlots = new ArrayList<>();

        LocalDate startDate = from.atZoneSameInstant(zone).toLocalDate();
        LocalDate endDate = to.minusSeconds(1).atZoneSameInstant(zone).toLocalDate();

        for (LocalDate day = startDate; !day.isAfter(endDate); day = day.plusDays(1)) {
            ZonedDateTime dayStart = ZonedDateTime.of(day, LocalTime.of(workDayStartHour, 0), zone);
            ZonedDateTime dayEnd = (workDayEndHour >= 24)
                    ? ZonedDateTime.of(day.plusDays(1), LocalTime.MIDNIGHT, zone)
                    : ZonedDateTime.of(day, LocalTime.of(workDayEndHour, 0), zone);

            for (ZonedDateTime cursor = dayStart;
                 !cursor.plusMinutes(safeDuration).isAfter(dayEnd);
                 cursor = cursor.plusMinutes(stepMinutes)) {
                OffsetDateTime slotStart = cursor.toOffsetDateTime();
                OffsetDateTime slotEnd = slotStart.plusMinutes(safeDuration);

                if (slotStart.isBefore(from) || slotEnd.isAfter(to)) {
                    continue;
                }
                if (now != null && slotStart.isBefore(now)) {
                    continue;
                }

                int hardBusy = 0;
                int tentativeOnly = 0;
                for (MemberBusyData m : members) {
                    boolean hasHard = false;
                    boolean hasTentative = false;
                    if (m.blocks() != null) {
                        for (BusyBlock b : m.blocks()) {
                            if (overlaps(slotStart, slotEnd, b.startTime(), b.endTime())) {
                                if (LEVEL_TENTATIVE.equals(b.busyLevel())) {
                                    hasTentative = true;
                                } else {
                                    hasHard = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (hasHard) {
                        hardBusy++;
                    } else if (hasTentative) {
                        tentativeOnly++;
                    }
                }

                int freeCount = totalMembers - hardBusy - tentativeOnly;
                boolean allFree = (hardBusy == 0 && tentativeOnly == 0);
                SuggestedSlot slot = new SuggestedSlot(
                        slotStart, slotEnd, freeCount, totalMembers, tentativeOnly, allFree);

                if (hardBusy == 0) {
                    allFreeSlots.add(slot);
                } else if (freeCount + tentativeOnly > 0) {
                    compromiseSlots.add(slot);
                }
            }
        }

        if (!allFreeSlots.isEmpty()) {
            allFreeSlots.sort(Comparator
                    .comparingInt(SuggestedSlot::tentativeMemberCount)
                    .thenComparing(SuggestedSlot::startTime));
            return selectDiverseSlots(allFreeSlots, safeDuration, maxSuggestions);
        }

        compromiseSlots.sort(Comparator
                .comparingInt((SuggestedSlot s) -> s.freeMemberCount() + s.tentativeMemberCount()).reversed()
                .thenComparingInt(SuggestedSlot::freeMemberCount).reversed()
                .thenComparing(SuggestedSlot::startTime));
        return selectDiverseSlots(compromiseSlots, safeDuration, Math.min(5, maxSuggestions));
    }

    /**
     * Ưu tiên chọn các khung giờ không quá dính sát nhau để gợi ý đa dạng hơn,
     * rồi mới lấp đầy bằng các khung liền kề nếu chưa đủ số lượng.
     */
    private static List<SuggestedSlot> selectDiverseSlots(
            List<SuggestedSlot> ranked, int durationMinutes, int limit) {
        if (ranked.size() <= limit) {
            return ranked;
        }
        List<SuggestedSlot> picked = new ArrayList<>();
        List<SuggestedSlot> deferred = new ArrayList<>();
        Duration minGap = Duration.ofMinutes(Math.max(30, durationMinutes));

        for (SuggestedSlot cand : ranked) {
            if (picked.size() >= limit) {
                break;
            }
            boolean tooClose = false;
            for (SuggestedSlot p : picked) {
                long diffSec = Math.abs(Duration.between(p.startTime(), cand.startTime()).toSeconds());
                if (diffSec < minGap.toSeconds()) {
                    tooClose = true;
                    break;
                }
            }
            if (tooClose) {
                deferred.add(cand);
            } else {
                picked.add(cand);
            }
        }

        for (SuggestedSlot d : deferred) {
            if (picked.size() >= limit) {
                break;
            }
            picked.add(d);
        }
        return picked;
    }
}
