// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import com.group6.bms.module2.internal.FakeModules.FakeModule5;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2.1 Smart scheduling (OSGi bundle). The component is created directly, the way the
 * OSGi Declarative Services runtime would: activate(config), then bind the other modules.
 * "Today" is fixed at Monday 4 Jan 2027, 10:00.
 */
class Module2SchedulingTest {

    static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    static final String GSC = "GSC Mid Valley Megamall";

    HallOperationsServiceImpl m2;
    FakeModule4 m4;

    static HallOperationsServiceImpl newModule2(Map<String, Object> extraConfig) {
        HallOperationsServiceImpl svc = new HallOperationsServiceImpl();
        ZoneId zone = ZoneId.systemDefault();
        svc.setClock(Clock.fixed(DAY.atTime(10, 0).atZone(zone).toInstant(), zone));
        Map<String, Object> config = new java.util.HashMap<>(extraConfig);
        config.put("jdbcUrl", "jdbc:h2:mem:m2test_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        svc.activate(config);
        return svc;
    }

    @BeforeEach
    void setUp() {
        m2 = newModule2(Map.of());
        m4 = new FakeModule4();
        // Module 4's two shows in Hall 1: Dune 14:00-16:50, Interstellar 19:00-21:50 (170 min each)
        m4.shows.add(FakeModules.show(1, "Dune: Part Two", GSC, DAY.atTime(14, 0)));
        m4.shows.add(FakeModules.show(3, "Interstellar IMAX", GSC, DAY.atTime(19, 0)));
        m2.bindBookingService(m4);
    }

    @Test
    void tcM201a_module4ShowsAreCopiedIntoHall1Schedule() {
        List<Map<String, Object>> schedule = m2.getHallSchedule(1, DAY);

        assertEquals(2, schedule.size());
        assertEquals(1, schedule.get(0).get("showId"));
        assertEquals("M4", schedule.get(0).get("source"));
        assertEquals(DAY.atTime(16, 50), schedule.get(0).get("end"));
        assertEquals(DAY.atTime(17, 10), schedule.get(0).get("hallFreeAt"), "end + 20-minute cleaning gap");
        assertEquals(18, schedule.get(0).get("classicPrice"));
        assertEquals(28, schedule.get(0).get("premiumPrice"));
        assertEquals(12, m2.listHalls().get(0).get("totalSeats"));
    }

    @Test
    void tcM201b_conflictRuleIncludesTheCleaningGapExactly() {
        // Dune keeps the hall busy until 17:10; Interstellar starts at 19:00
        assertTrue(m2.hasSchedulingConflict(1, DAY.atTime(15, 0), 90, 20), "inside Dune");
        assertTrue(m2.hasSchedulingConflict(1, DAY.atTime(17, 9), 90, 20), "1 minute into Dune's cleaning gap");
        assertFalse(m2.hasSchedulingConflict(1, DAY.atTime(17, 10), 90, 20), "17:10-18:40 + 20 min = 19:00, just fits");
        assertTrue(m2.hasSchedulingConflict(1, DAY.atTime(17, 10), 91, 20), "1 minute too long");
        assertFalse(m2.hasSchedulingConflict(2, DAY.atTime(15, 0), 90, 20), "Hall 2 is empty");
    }

    @Test
    void tcM201c_scheduleShowSavesItAndRejectsAClash() {
        Map<String, Object> created = m2.scheduleShow(2, "Wicked", DAY.atTime(13, 0), 160, null, 20, 35, 7);

        assertEquals(HallOperationsServiceImpl.FIRST_M2_SHOW_ID, created.get("showId"));
        assertEquals("M2", created.get("source"));
        assertEquals(DAY.atTime(15, 40), created.get("end"));
        assertEquals(1, m2.getHallSchedule(2, DAY).size());

        IllegalStateException clash = assertThrows(IllegalStateException.class,
                () -> m2.scheduleShow(2, "Moana 2", DAY.atTime(15, 30), 100, null, 20, 35, 7));
        assertTrue(clash.getMessage().startsWith("SCHEDULING_CONFLICT"));
        assertTrue(clash.getMessage().contains("show " + HallOperationsServiceImpl.FIRST_M2_SHOW_ID));

        Map<String, Object> second = m2.scheduleShow(2, "Moana 2", DAY.atTime(16, 0), 100, null, 20, 35, 7);
        assertEquals(HallOperationsServiceImpl.FIRST_M2_SHOW_ID + 1, second.get("showId"));
    }

    @Test
    void tcM201d_invalidRequestsAreRejectedWithClearCodes() {
        assertCode("START_IN_PAST", () -> m2.checkSchedule(1, "X", DAY.atTime(9, 30), 100, null));
        assertCode("OUTSIDE_OPERATING_HOURS", () -> m2.checkSchedule(1, "X", DAY.plusDays(1).atTime(8, 30), 100, null));
        assertCode("INVALID_BUFFER", () -> m2.checkSchedule(1, "X", DAY.atTime(12, 0), 100, 200));
        assertCode("INVALID_DURATION", () -> m2.checkSchedule(1, "X", DAY.atTime(12, 0), 0, null));
        assertCode("HALL_NOT_FOUND", () -> m2.checkSchedule(99, "X", DAY.atTime(12, 0), 100, null));
        assertCode("INVALID_PRICE", () -> m2.scheduleShow(2, "X", DAY.atTime(12, 0), 100, null, 0, 30, 7));
    }

    @Test
    void tcM201e_worksWhenModule4IsNotRunning() {
        HallOperationsServiceImpl alone = newModule2(Map.of());

        assertTrue(alone.getHallSchedule(1, DAY).isEmpty(), "no Module 4, so no imported shows");
        Map<String, Object> created = alone.scheduleShow(1, "Wicked", DAY.atTime(12, 0), 160, null, 20, 35, null);
        assertEquals("ACTIVE", created.get("status"));

        // Module 4 goes away at runtime (bundle stopped): Module 2 keeps working
        assertEquals(2, m2.getHallSchedule(1, DAY).size());
        m2.unbindBookingService(m4);
        assertEquals(2, m2.getHallSchedule(1, DAY).size(), "already-copied shows stay");
    }

    @Test
    void tcM201f_module5StaffCheckWhenAvailable() {
        m2.bindAuthLoyalty(new FakeModule5(false));
        SecurityException denied = assertThrows(SecurityException.class,
                () -> m2.scheduleShow(2, "Wicked", DAY.atTime(12, 0), 160, null, 20, 35, 7));
        assertTrue(denied.getMessage().startsWith("ACCESS_DENIED"));
        assertThrows(SecurityException.class,
                () -> m2.scheduleShow(2, "Wicked", DAY.atTime(12, 0), 160, null, 20, 35, null));

        m2.bindAuthLoyalty(new FakeModule5(true));
        assertEquals("ACTIVE", m2.scheduleShow(2, "Wicked", DAY.atTime(12, 0), 160, null, 20, 35, 7).get("status"));
    }

    @Test
    void tcM201g_cleaningGapChangesLiveThroughConfigAdmin() {
        // 16:50 start: clashes with Dune's 20-minute cleaning gap
        assertEquals(true, m2.checkSchedule(1, "Short film", DAY.atTime(16, 50), 120, null).get("conflict"));

        m2.modified(Map.of("defaultBufferMinutes", 0)); // what ConfigAdmin does at runtime, no restart

        Map<String, Object> check = m2.checkSchedule(1, "Short film", DAY.atTime(16, 50), 120, null);
        assertEquals(false, check.get("conflict"));
        assertEquals(0, check.get("bufferMinutes"));
    }

    private static void assertCode(String code, org.junit.jupiter.api.function.Executable call) {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, call);
        assertTrue(ex.getMessage().startsWith(code), "expected " + code + " but got: " + ex.getMessage());
    }
}
