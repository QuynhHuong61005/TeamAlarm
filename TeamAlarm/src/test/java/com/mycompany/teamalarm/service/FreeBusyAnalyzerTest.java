package com.mycompany.teamalarm.service;

import static org.junit.jupiter.api.Assertions.*;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class FreeBusyAnalyzerTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void findsAllFreeSlotSkippingHardBusyAndPrioritizesNoTentative() {
        OffsetDateTime from = OffsetDateTime.parse("2026-12-28T07:00:00+07:00");
        OffsetDateTime to = OffsetDateTime.parse("2026-12-28T13:00:00+07:00");
        OffsetDateTime now = OffsetDateTime.parse("2026-12-28T06:00:00+07:00");

        FreeBusyAnalyzer.MemberBusyData alice = new FreeBusyAnalyzer.MemberBusyData(
                1L, "alice", "Alice", "OWNER",
                List.of(new FreeBusyAnalyzer.BusyBlock(
                        OffsetDateTime.parse("2026-12-28T07:00:00+07:00"),
                        OffsetDateTime.parse("2026-12-28T09:00:00+07:00"),
                        FreeBusyAnalyzer.LEVEL_BUSY, "Họp sáng", false, 1L, "Nhóm")));

        FreeBusyAnalyzer.MemberBusyData bob = new FreeBusyAnalyzer.MemberBusyData(
                2L, "bob", "Bob", "EDITOR",
                List.of(new FreeBusyAnalyzer.BusyBlock(
                        OffsetDateTime.parse("2026-12-28T09:00:00+07:00"),
                        OffsetDateTime.parse("2026-12-28T10:00:00+07:00"),
                        FreeBusyAnalyzer.LEVEL_TENTATIVE, "Bận", true, null, null)));

        List<FreeBusyAnalyzer.SuggestedSlot> slots = FreeBusyAnalyzer.findSuggestedSlots(
                List.of(alice, bob), from, to, 60, 7, 13, VN, now, 5);

        assertFalse(slots.isEmpty());
        // First suggested slot should be 100% free (no hard busy, no tentative) at 10:00
        FreeBusyAnalyzer.SuggestedSlot best = slots.get(0);
        assertTrue(best.allFree());
        assertEquals(2, best.freeMemberCount());
        assertEquals(0, best.tentativeMemberCount());
        assertEquals(OffsetDateTime.parse("2026-12-28T10:00:00+07:00"), best.startTime());
    }

    @Test
    void fallsBackToCompromiseSlotsWhenNoAllFreeSlotExists() {
        OffsetDateTime from = OffsetDateTime.parse("2026-12-28T09:00:00+07:00");
        OffsetDateTime to = OffsetDateTime.parse("2026-12-28T11:00:00+07:00");
        OffsetDateTime now = OffsetDateTime.parse("2026-12-28T06:00:00+07:00");

        FreeBusyAnalyzer.MemberBusyData alice = new FreeBusyAnalyzer.MemberBusyData(
                1L, "alice", "Alice", "OWNER",
                List.of(new FreeBusyAnalyzer.BusyBlock(from, to, FreeBusyAnalyzer.LEVEL_BUSY, "Bận cả buổi", false, 1L, null)));
        FreeBusyAnalyzer.MemberBusyData bob = new FreeBusyAnalyzer.MemberBusyData(
                2L, "bob", "Bob", "EDITOR", List.of());

        List<FreeBusyAnalyzer.SuggestedSlot> slots = FreeBusyAnalyzer.findSuggestedSlots(
                List.of(alice, bob), from, to, 60, 9, 11, VN, now, 5);

        assertFalse(slots.isEmpty());
        assertFalse(slots.get(0).allFree());
        assertEquals(1, slots.get(0).freeMemberCount());
        assertEquals(2, slots.get(0).totalMemberCount());
    }
}
