// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.group6.bms.module2.internal.Module2SchedulingTest.DAY;
import static com.group6.bms.module2.internal.Module2SchedulingTest.GSC;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M2.3 Dynamic pricing (OSGi bundle). "Now" is Monday 4 Jan 2027, 10:00.
 * Base prices (Module 4 OSGi seats): classic 1A-1F RM 18, premium 2A-2F RM 28.
 */
class Module2PricingTest {

    HallOperationsServiceImpl m2;
    FakeModule4 m4;

    @BeforeEach
    void setUp() {
        m2 = Module2SchedulingTest.newModule2(Map.of());
        m4 = new FakeModule4();
        m4.shows.add(FakeModules.show(1, "Weekday afternoon", GSC, DAY.atTime(14, 0)));             // Mon 14:00
        m4.shows.add(FakeModules.show(3, "Weekday evening", GSC, DAY.atTime(19, 0)));               // Mon 19:00
        m4.shows.add(FakeModules.show(5, "Saturday night", GSC, DAY.plusDays(5).atTime(20, 0)));    // Sat 9 Jan 20:00
        m4.shows.add(FakeModules.show(7, "Next Monday", GSC, DAY.plusDays(7).atTime(14, 0)));       // Mon 11 Jan 14:00
        m2.bindBookingService(m4);
    }

    @Test
    void tcM203a_weekdayOffPeakSameDayIsBasePrice() {
        Map<String, Object> q = m2.getPriceQuote(1, "1a", null);
        assertEquals(new BigDecimal("18.00"), q.get("finalPrice"));
        assertEquals(List.of(), q.get("appliedRules"));
        assertEquals("CLASSIC", q.get("seatType"));
    }

    @Test
    void tcM203b_weekendPeakEarlyBirdRulesMultiply() {
        // 18 x 1.20 x 1.15 x 0.90 = 22.356 -> nearest RM 0.50 = 22.50
        Map<String, Object> classic = m2.getPriceQuote(5, "1A", null);
        assertEquals(new BigDecimal("22.50"), classic.get("finalPrice"));
        assertEquals(3, ((List<?>) classic.get("appliedRules")).size());
        // 28 x 1.20 x 1.15 x 0.90 = 34.776 -> 35.00 (premium tier comes from the base price)
        assertEquals(new BigDecimal("35.00"), m2.getPriceQuote(5, "2A", null).get("finalPrice"));
        // Booked on Friday (1 day ahead): no early bird -> 18 x 1.20 x 1.15 = 24.84 -> 25.00
        Map<String, Object> friday = m2.getPriceQuote(5, "1A", DAY.plusDays(4).atTime(12, 0));
        assertEquals(new BigDecimal("25.00"), friday.get("finalPrice"));
        assertEquals(2, ((List<?>) friday.get("appliedRules")).size());
        // Weekday peak only: 18 x 1.15 = 20.70 -> 20.50
        assertEquals(new BigDecimal("20.50"), m2.getPriceQuote(3, "1A", null).get("finalPrice"));
    }

    @Test
    void tcM203c_minAndMaxLimitsWithLiveConfigAdminChange() {
        // ConfigAdmin changes the rules while the bundle runs (no restart)
        m2.modified(Map.of("weekendSurchargePercent", 100, "peakSurchargePercent", 100, "earlyBirdDiscountPercent", 50));

        // 18 x 2 x 2 = 72 -> capped at 150% of 18 = 27.00
        Map<String, Object> capped = m2.getPriceQuote(5, "1A", DAY.plusDays(4).atTime(12, 0));
        assertEquals(new BigDecimal("27.00"), capped.get("finalPrice"));
        assertEquals(true, capped.get("limitApplied"));
        // 7 days ahead: 18 x 0.5 = 9 -> raised to 70% of 18 = 12.60 -> rounded up to 13.00
        Map<String, Object> floor = m2.getPriceQuote(7, "1A", null);
        assertEquals(new BigDecimal("13.00"), floor.get("finalPrice"));
        assertEquals(true, floor.get("limitApplied"));
        assertEquals(100, m2.getPricingRules().get("weekendSurchargePercent"));
    }

    @Test
    void tcM203d_turningPricingOffGivesBasePrice() {
        m2.modified(Map.of("dynamicPricingEnabled", "false"));

        Map<String, Object> q = m2.getPriceQuote(5, "1A", null);
        assertEquals(new BigDecimal("18.00"), q.get("finalPrice"));
        assertEquals(false, q.get("dynamicPricingEnabled"));
        assertEquals(false, m2.getPricingRules().get("dynamicPricingEnabled"));
    }

    @Test
    void tcM203e_invalidRequestsAreRejected() {
        assertCode("SHOW_STARTED", () -> m2.getPriceQuote(1, "1A", DAY.atTime(14, 0)));
        assertCode("INVALID_SEAT_NO", () -> m2.getPriceQuote(1, "9Z", null));
        assertCode("INVALID_SEAT_NO", () -> m2.getPriceQuote(1, " ", null));
        assertCode("SHOW_NOT_FOUND", () -> m2.getPriceQuote(999, "1A", null));
    }

    @Test
    void tcM203f_module4HookAndSeatMapUseTheSamePrice() {
        // What Module 4 calls on every seat hold
        assertEquals(new BigDecimal("22.50"), m2.calculateDynamicPrice(5, "1A", null));

        m2.changeSeatBlocks(5, List.of("1B"), "VIP", null, true, 7);
        Map<String, Object> map = m2.getSeatMap(5);
        assertEquals(new BigDecimal("22.50"), Module2SeatBlockingTest.seat(map, "1A").get("currentPrice"));
        assertNull(Module2SeatBlockingTest.seat(map, "1B").get("currentPrice"), "blocked seats are not on sale");
    }

    @Test
    void tcM203g_module2ScheduledShowsArePricedWithoutModule4() {
        HallOperationsServiceImpl alone = Module2SchedulingTest.newModule2(Map.of());
        int showId = (int) alone.scheduleShow(2, "Wicked", DAY.plusDays(5).atTime(13, 0), 160, null, 20, 35, null).get("showId");

        // Saturday + early bird: 20 x 1.20 x 0.90 = 21.60 -> 21.50 ; premium 35 x 1.08 = 37.80 -> 38.00
        assertEquals(new BigDecimal("21.50"), alone.calculateDynamicPrice(showId, "1A", null));
        assertEquals(new BigDecimal("38.00"), alone.calculateDynamicPrice(showId, "3A", null));
    }

    private static void assertCode(String code, org.junit.jupiter.api.function.Executable call) {
        RuntimeException ex = assertThrows(RuntimeException.class, call);
        assertTrue(ex.getMessage().startsWith(code), "expected " + code + " but got: " + ex.getMessage());
    }
}
