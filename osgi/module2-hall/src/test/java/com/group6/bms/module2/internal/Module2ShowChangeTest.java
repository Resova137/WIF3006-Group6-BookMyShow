// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule3;
import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import com.group6.bms.module2.internal.FakeModules.FakeModule5;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.group6.bms.module2.internal.FakeModules.booking;
import static com.group6.bms.module2.internal.Module2SchedulingTest.DAY;
import static com.group6.bms.module2.internal.Module2SchedulingTest.GSC;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M2.4 Show cancellation and rescheduling (OSGi bundle). "Now" is Monday 4 Jan 2027, 10:00.
 * Hall 1: show 1 Dune 14:00-16:50, show 3 Interstellar 19:00-21:50.
 * Show 1 bookings: BMS-1 (user 11) and BMS-2 (user 12) confirmed, BMS-3 (user 11) already cancelled.
 */
class Module2ShowChangeTest {

    HallOperationsServiceImpl m2;
    FakeModule4 m4;
    FakeModule3 m3;

    @BeforeEach
    void setUp() {
        m2 = Module2SchedulingTest.newModule2(Map.of());
        m4 = new FakeModule4();
        m3 = new FakeModule3();
        m4.shows.add(FakeModules.show(1, "Dune: Part Two", GSC, DAY.atTime(14, 0), "1A", "1B"));
        m4.shows.add(FakeModules.show(3, "Interstellar IMAX", GSC, DAY.atTime(19, 0), "2C"));
        m4.shows.add(FakeModules.show(2, "Morning show", GSC, DAY.atTime(9, 30)));
        m4.bookings.add(booking("BMS-1", 11, 1, "CONFIRMED", "1A"));
        m4.bookings.add(booking("BMS-2", 12, 1, "CONFIRMED", "1B"));
        m4.bookings.add(booking("BMS-3", 11, 1, "CANCELLED", "1C"));
        m4.bookings.add(booking("BMS-4", 13, 3, "CONFIRMED", "2C"));
        m2.bindBookingService(m4);
        m2.bindNotifications(m3);
    }

    @Test
    void tcM204a_detectAffectedBookingsListsConfirmedOnly() {
        assertEquals(List.of("BMS-1", "BMS-2"), m2.detectAffectedBookings(1));
        assertEquals(List.of("BMS-4"), m2.detectAffectedBookings(3));
    }

    @Test
    void tcM204b_cancelShowRefundsEveryBookingAndBlocksAllSeats() {
        Map<String, Object> result = m2.cancelShow(1, "Projector failure", 7);

        assertEquals("CANCELLED", result.get("changeType"));
        assertEquals(List.of("BMS-1", "BMS-2"), result.get("affectedBookings"));
        assertEquals(List.of("BMS-1", "BMS-2"), m4.cancelledRefs, "Module 4 asked to cancel each booking");
        List<?> refunds = (List<?>) result.get("refunds");
        assertEquals(2, refunds.size());
        assertEquals(100, ((Map<?, ?>) refunds.get(0)).get("refundPercent"), "cinema-initiated = full refund");
        assertEquals(2, result.get("notificationsSent"));
        assertEquals(List.of("11:SHOW_CANCELLED", "12:SHOW_CANCELLED"), m3.sent);

        // Module 4 can no longer sell any seat of this show, and the hall slot is free again
        assertTrue(m2.isSeatBlocked(1, "1F"));
        assertFalse(m2.hasSchedulingConflict(1, DAY.atTime(14, 0), 120, 20));
        assertEquals("CANCELLED", m2.getSeatMap(1).get("showStatus"));
        RuntimeException noPrice = assertThrows(RuntimeException.class, () -> m2.getPriceQuote(1, "1F", null));
        assertTrue(noPrice.getMessage().startsWith("SHOW_CANCELLED"));

        IllegalStateException again = assertThrows(IllegalStateException.class, () -> m2.cancelShow(1, "Again", 7));
        assertTrue(again.getMessage().startsWith("SHOW_ALREADY_CANCELLED"));

        Map<String, Object> logEntry = m2.getShowChanges(1).get(0);
        assertEquals(2, logEntry.get("affectedBookings"));
        assertEquals(2, logEntry.get("refundsIssued"));
        assertEquals(2, logEntry.get("notificationsSent"));
    }

    @Test
    void tcM204c_oneFailedRefundDoesNotStopTheOthers() {
        m4.failRefs.add("BMS-2");

        Map<String, Object> result = m2.cancelShow(1, "Flooding", 7);

        assertEquals(1, ((List<?>) result.get("refunds")).size());
        assertEquals(1, ((List<?>) result.get("refundFailures")).size());
        assertTrue(result.get("message").toString().contains("1 of 2"));
        assertTrue(m2.isSeatBlocked(1, "1A"), "the show stays cancelled");
        assertEquals(1, m2.getShowChanges(1).get(0).get("refundFailures"));
    }

    @Test
    void tcM204d_missingModule3OrModule4IsHandledSafely() {
        m2.unbindNotifications(m3);
        Map<String, Object> noAlerts = m2.cancelShow(1, "Power cut", 7);
        assertEquals(0, noAlerts.get("notificationsSent"));
        assertEquals(2, noAlerts.get("notificationsSkipped"));

        HallOperationsServiceImpl alone = Module2SchedulingTest.newModule2(Map.of());
        int showId = (int) alone.scheduleShow(2, "Wicked", DAY.atTime(20, 0), 160, null, 20, 35, null).get("showId");
        Map<String, Object> result = alone.cancelShow(showId, "Low demand", null);
        assertEquals(List.of(), result.get("affectedBookings"), "no Module 4 means no bookings to refund");
        assertTrue(alone.isSeatBlocked(showId, "1A"));
    }

    @Test
    void tcM204e_rescheduleIgnoresOwnSlotButRejectsClashes() {
        IllegalStateException clash = assertThrows(IllegalStateException.class,
                () -> m2.rescheduleShow(1, DAY.atTime(16, 0), null, "Late start", 7)); // 16:00-18:50 +20 > 19:00
        assertTrue(clash.getMessage().startsWith("SCHEDULING_CONFLICT"));
        RuntimeException same = assertThrows(RuntimeException.class,
                () -> m2.rescheduleShow(1, DAY.atTime(14, 0), null, null, 7));
        assertTrue(same.getMessage().startsWith("SAME_TIME"));

        // 15:00-17:50 overlaps its OWN old slot (ignored) and ends 18:10 with cleaning, before 19:00
        Map<String, Object> moved = m2.rescheduleShow(1, DAY.atTime(15, 0), null, "Projector maintenance", 7);

        assertEquals("RESCHEDULED", moved.get("changeType"));
        assertEquals(DAY.atTime(14, 0), moved.get("oldStartTime"));
        assertEquals(DAY.atTime(15, 0), moved.get("newStartTime"));
        assertEquals(List.of("11:SHOW_RESCHEDULED", "12:SHOW_RESCHEDULED"), m3.sent);
        assertEquals(true, moved.get("module4TimeUpdated"), "Module 4's copy of the show time is updated too");
        assertEquals(List.of("1@" + DAY.atTime(15, 0)), m4.timeUpdates);
        assertNull(moved.get("note"));
        Map<String, Object> inSchedule = m2.getHallSchedule(1, DAY).stream()
                .filter(s -> Integer.valueOf(1).equals(s.get("showId"))).findFirst().orElseThrow();
        assertEquals(DAY.atTime(15, 0), inSchedule.get("start"));
        assertEquals("RESCHEDULED", m2.getSeatMap(1).get("showStatus"));
        assertFalse(m2.isSeatBlocked(1, "1F"), "a moved show stays on sale");
        assertEquals(DAY.atTime(15, 0), m2.getPriceQuote(1, "1F", null).get("showStart"), "pricing uses the new time");
    }

    @Test
    void tcM204g_rescheduleStandsEvenIfModule4CannotUpdateItsTime() {
        m4.refuseTimeUpdates = true;

        Map<String, Object> moved = m2.rescheduleShow(1, DAY.atTime(15, 0), null, null, 7);

        assertEquals("RESCHEDULED", moved.get("changeType"));
        assertEquals(false, moved.get("module4TimeUpdated"));
        assertNotNull(moved.get("note"), "explains that Module 4 still has the old time");
        assertEquals(DAY.atTime(15, 0), m2.getPriceQuote(1, "1F", null).get("showStart"), "Module 2 still uses the new time");
    }

    @Test
    void tcM204f_invalidRequestsAndStaffCheck() {
        assertThrows(IllegalArgumentException.class, () -> m2.cancelShow(1, " ", 7));
        RuntimeException started = assertThrows(RuntimeException.class, () -> m2.cancelShow(2, "Late", 7));
        assertTrue(started.getMessage().startsWith("SHOW_STARTED"));
        RuntimeException past = assertThrows(RuntimeException.class,
                () -> m2.rescheduleShow(1, DAY.atTime(9, 0), null, null, 7));
        assertTrue(past.getMessage().startsWith("START_IN_PAST"));

        m2.bindAuthLoyalty(new FakeModule5(false));
        assertThrows(SecurityException.class, () -> m2.cancelShow(1, "No permission", 7));
        assertTrue(m4.cancelledRefs.isEmpty(), "nothing refunded when the request is refused");
    }
}
