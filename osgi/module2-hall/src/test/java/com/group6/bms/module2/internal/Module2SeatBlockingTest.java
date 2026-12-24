// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import com.group6.bms.module2.internal.FakeModules.FakeModule5;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.group6.bms.module2.internal.Module2SchedulingTest.DAY;
import static com.group6.bms.module2.internal.Module2SchedulingTest.GSC;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M2.2 Seat map with maintenance / VIP seat blocking (OSGi bundle).
 * Show 1 (Dune, 14:00): seat 1C is booked, seat 1D is held by a customer in checkout.
 */
class Module2SeatBlockingTest {

    HallOperationsServiceImpl m2;
    FakeModule4 m4;

    @BeforeEach
    void setUp() {
        m2 = Module2SchedulingTest.newModule2(Map.of());
        m4 = new FakeModule4();
        m4.shows.add(FakeModules.withHeld(FakeModules.show(1, "Dune: Part Two", GSC, DAY.atTime(14, 0), "1C"), "1D"));
        m4.shows.add(FakeModules.show(2, "Morning show", GSC, DAY.atTime(9, 0))); // already started (it is 10:00)
        m2.bindBookingService(m4);
    }

    @Test
    void tcM202a_blockMaintenanceAndVipSeatsShowsOnSeatMap() {
        Map<String, Object> result = m2.changeSeatBlocks(1, List.of(" 1a", "1A"), "maintenance", "Broken recliner", true, 7);
        m2.changeSeatBlocks(1, List.of("2F"), "VIP", "Guest of honour", true, 7);

        assertEquals("BLOCKED", result.get("action"));
        assertEquals(List.of("1A"), result.get("seatNos"), "seat numbers are cleaned and de-duplicated");
        assertTrue(m2.isSeatBlocked(1, "1A"));
        assertTrue(m2.isSeatBlocked(1, "2f"));
        assertFalse(m2.isSeatBlocked(1, "1B"));

        Map<String, Object> map = m2.getSeatMap(1);
        assertEquals(12, map.get("totalSeats"));
        assertEquals(2, map.get("blockedSeats"));
        assertEquals(1, map.get("bookedSeats"));
        assertEquals(1, map.get("heldSeats"));
        assertEquals(8, map.get("availableSeats"));
        Map<String, Object> seat1A = seat(map, "1A");
        assertEquals("BLOCKED_MAINTENANCE", seat1A.get("state"));
        assertEquals("Broken recliner", seat1A.get("blockNote"));
        assertEquals("BLOCKED_VIP", seat(map, "2F").get("state"));
        assertEquals("BOOKED", seat(map, "1C").get("state"));
        assertEquals("HELD", seat(map, "1D").get("state"));

        assertEquals(2, m2.getSeatBlockHistory(1).size());
    }

    @Test
    void tcM202b_allOrNothingWhenOneSeatIsBookedOrHeld() {
        IllegalStateException booked = assertThrows(IllegalStateException.class,
                () -> m2.changeSeatBlocks(1, List.of("1B", "1C"), "MAINTENANCE", null, true, 7));
        assertTrue(booked.getMessage().startsWith("SEAT_ALREADY_BOOKED"));

        IllegalStateException held = assertThrows(IllegalStateException.class,
                () -> m2.changeSeatBlocks(1, List.of("1B", "1D"), "MAINTENANCE", null, true, 7));
        assertTrue(held.getMessage().startsWith("SEAT_HELD"));

        assertFalse(m2.isSeatBlocked(1, "1B"), "1B must NOT be blocked: nothing changes when one seat fails");
        assertTrue(m2.getSeatBlockHistory(1).isEmpty());
    }

    @Test
    void tcM202c_unblockPutsSeatBackOnSaleAndKeepsHistory() {
        m2.changeSeatBlocks(1, List.of("1A", "1B"), "MAINTENANCE", null, true, 7);

        IllegalStateException twice = assertThrows(IllegalStateException.class,
                () -> m2.changeSeatBlocks(1, List.of("1A"), "VIP", null, true, 7));
        assertTrue(twice.getMessage().startsWith("ALREADY_BLOCKED"));

        Map<String, Object> result = m2.changeSeatBlocks(1, List.of("1A"), null, null, false, 8);
        assertEquals("UNBLOCKED", result.get("action"));
        assertEquals(1, result.get("totalBlockedSeats"));
        assertFalse(m2.isSeatBlocked(1, "1A"));
        assertTrue(m2.isSeatBlocked(1, "1B"));

        IllegalStateException notBlocked = assertThrows(IllegalStateException.class,
                () -> m2.changeSeatBlocks(1, List.of("1A"), null, null, false, 8));
        assertTrue(notBlocked.getMessage().startsWith("NOT_BLOCKED"));

        Map<String, Object> released = m2.getSeatBlockHistory(1).stream()
                .filter(h -> "1A".equals(h.get("seatNo"))).findFirst().orElseThrow();
        assertEquals(false, released.get("active"));
        assertEquals(8, released.get("unblockedBy"));
    }

    @Test
    void tcM202d_invalidRequestsAreRejected() {
        assertCode("INVALID_BLOCK_REASON", () -> m2.changeSeatBlocks(1, List.of("1A"), "PARTY", null, true, 7));
        assertCode("INVALID_SEAT_NO", () -> m2.changeSeatBlocks(1, List.of("9Z"), "VIP", null, true, 7));
        assertCode("SHOW_NOT_FOUND", () -> m2.changeSeatBlocks(999, List.of("1A"), "VIP", null, true, 7));
        assertCode("INVALID_REQUEST", () -> m2.changeSeatBlocks(1, List.of(" "), "VIP", null, true, 7));
        assertCode("SHOW_STARTED", () -> m2.changeSeatBlocks(2, List.of("1A"), "VIP", null, true, 7));
    }

    @Test
    void tcM202e_worksForModule2ShowsWithoutModule4() {
        HallOperationsServiceImpl alone = Module2SchedulingTest.newModule2(Map.of());
        int showId = (int) alone.scheduleShow(2, "Wicked", DAY.atTime(20, 0), 160, null, 20, 35, null).get("showId");

        alone.changeSeatBlocks(showId, List.of("3F"), "VIP", null, true, null);

        Map<String, Object> map = alone.getSeatMap(showId);
        assertEquals(18, map.get("totalSeats"), "Hall 2 layout: rows 1-3, seats A-F");
        assertEquals("PREMIUM", seat(map, "3F").get("seatType"));
        assertEquals(35, seat(map, "3F").get("basePrice"));
        assertEquals("BLOCKED_VIP", seat(map, "3F").get("state"));
        assertTrue(alone.isSeatBlocked(showId, "3F"));
        // never throws for unknown shows or blank seats (Module 4 calls this on every hold)
        assertFalse(alone.isSeatBlocked(12345, "1A"));
        assertFalse(alone.isSeatBlocked(showId, " "));
    }

    @Test
    void tcM202f_module4HookIsLockFreeAndStaffCheckApplies() {
        m2.changeSeatBlocks(1, List.of("1A"), "MAINTENANCE", null, true, 7);
        int callsBefore = m4.listShowsCalls;
        for (int i = 0; i < 20; i++) {
            m2.isSeatBlocked(1, "1A");
        }
        assertEquals(callsBefore, m4.listShowsCalls,
                "isSeatBlocked must not call back into Module 4 (Module 4 calls it while holding its booking lock)");

        m2.bindAuthLoyalty(new FakeModule5(false));
        SecurityException denied = assertThrows(SecurityException.class,
                () -> m2.changeSeatBlocks(1, List.of("1B"), "VIP", null, true, 7));
        assertTrue(denied.getMessage().startsWith("ACCESS_DENIED"));
        // the shared-contract method has no user id, so with Module 5 present it must be refused
        SecurityException noId = assertThrows(SecurityException.class,
                () -> m2.updateSeatBlockStatus(1, List.of("1B"), "VIP", true));
        assertTrue(noId.getMessage().startsWith("STAFF_ID_REQUIRED"));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> seat(Map<String, Object> seatMap, String seatNo) {
        for (Map<String, Object> row : (List<Map<String, Object>>) seatMap.get("rows")) {
            for (Map<String, Object> cell : (List<Map<String, Object>>) row.get("seats")) {
                if (seatNo.equals(cell.get("seatNo"))) {
                    return cell;
                }
            }
        }
        throw new AssertionError("Seat " + seatNo + " not on the seat map");
    }

    private static void assertCode(String code, org.junit.jupiter.api.function.Executable call) {
        RuntimeException ex = assertThrows(RuntimeException.class, call);
        assertTrue(ex.getMessage().startsWith(code), "expected " + code + " but got: " + ex.getMessage());
    }
}
