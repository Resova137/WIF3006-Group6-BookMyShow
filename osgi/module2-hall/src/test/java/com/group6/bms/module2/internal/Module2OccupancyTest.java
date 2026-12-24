// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.group6.bms.module2.internal.FakeModules.booking;
import static com.group6.bms.module2.internal.Module2SchedulingTest.DAY;
import static com.group6.bms.module2.internal.Module2SchedulingTest.GSC;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M2.5 Occupancy and hall utilisation (OSGi bundle). "Now" is Monday 4 Jan 2027, 10:00.
 * Show 1 (14:00): 1A, 1B, 2A booked, 1D held. Show 3 (19:00): 9 of 12 seats booked.
 */
class Module2OccupancyTest {

    HallOperationsServiceImpl m2;
    FakeModule4 m4;

    @BeforeEach
    void setUp() {
        m2 = Module2SchedulingTest.newModule2(Map.of());
        m4 = new FakeModule4();
        m4.shows.add(FakeModules.withHeld(FakeModules.show(1, "Dune: Part Two", GSC, DAY.atTime(14, 0), "1A", "1B", "2A"), "1D"));
        m4.shows.add(FakeModules.show(3, "Interstellar IMAX", GSC, DAY.atTime(19, 0),
                "1A", "1B", "1C", "1D", "1E", "1F", "2A", "2B", "2C"));
        m4.bookings.add(booking("BMS-1", 11, 1, "CONFIRMED", "1A", "1B"));
        m4.bookings.add(booking("BMS-2", 12, 1, "CONFIRMED", "2A"));
        m4.bookings.add(booking("BMS-3", 13, 1, "CANCELLED", "1C"));
        m2.bindBookingService(m4);
    }

    @Test
    void tcM205a_occupancyLeavesBlockedSeatsOutOfTheSellableTotal() {
        m2.changeSeatBlocks(1, List.of("1F"), "MAINTENANCE", null, true, 7);

        Map<String, Object> o = m2.getOccupancy(1);
        assertEquals(12, o.get("totalSeats"));
        assertEquals(1, o.get("blockedSeats"));
        assertEquals(11, o.get("sellableSeats"));
        assertEquals(3, o.get("bookedSeats"));
        assertEquals(1, o.get("heldSeats"), "held seats are shown but not counted as booked");
        assertEquals(7, o.get("availableSeats"));
        assertEquals(27.3, o.get("occupancyPercent"), "3 / 11 = 27.3%");
        assertEquals("LOW", o.get("occupancyLevel"));
        assertEquals(new BigDecimal("36.00"), o.get("confirmedRevenue"), "2 confirmed bookings x RM 18");
        assertEquals(27.3, m2.calculateHallOccupancyRate(1), "interface method gives the same number");
    }

    @Test
    void tcM205b_levelsGoFromHighToSoldOutToCancelled() {
        assertEquals("HIGH", m2.getOccupancy(3).get("occupancyLevel"), "9 / 12 = 75%");
        assertEquals(75.0, m2.getOccupancy(3).get("occupancyPercent"));

        m2.changeSeatBlocks(3, List.of("2D", "2E", "2F"), "VIP", null, true, 7);
        Map<String, Object> soldOut = m2.getOccupancy(3);
        assertEquals("SOLD_OUT", soldOut.get("occupancyLevel"), "every sellable seat is booked");
        assertEquals(100.0, soldOut.get("occupancyPercent"));

        m2.cancelShow(1, "Projector failure", 7);
        Map<String, Object> cancelled = m2.getOccupancy(1);
        assertEquals("CANCELLED", cancelled.get("occupancyLevel"));
        assertEquals(0, cancelled.get("sellableSeats"));
        assertEquals(0.0, cancelled.get("occupancyPercent"));
    }

    @Test
    void tcM205c_hallUtilisationIsScreeningMinutesOverOpeningMinutes() {
        Map<String, Object> u = m2.getHallUtilisation(1, DAY);

        assertEquals(900, u.get("openingMinutes"), "09:00-24:00");
        assertEquals(2, u.get("showCount"));
        assertEquals(340, u.get("screeningMinutes"), "2 shows x 170 min");
        assertEquals(40, u.get("cleaningMinutes"));
        assertEquals(520, u.get("idleMinutes"));
        assertEquals(37.8, u.get("utilisationPercent"), "340 / 900");
        assertEquals(50.0, u.get("averageOccupancyPercent"), "(25% + 75%) / 2");

        m2.cancelShow(1, "Projector failure", 7);
        Map<String, Object> after = m2.getHallUtilisation(1, DAY);
        assertEquals(1, after.get("showCount"));
        assertEquals(1, after.get("cancelledShows"));
        assertEquals(18.9, after.get("utilisationPercent"), "a cancelled show no longer uses the hall");
    }

    @Test
    void tcM205d_closingHourCanBeChangedLiveAndEmptyHallsWork() {
        m2.modified(Map.of("closingHour", 23));
        assertEquals(840, m2.getHallUtilisation(1, DAY).get("openingMinutes"), "09:00-23:00");

        Map<String, Object> empty = m2.getHallUtilisation(2, DAY);
        assertEquals(0, empty.get("showCount"));
        assertEquals(0.0, empty.get("utilisationPercent"));
        assertEquals(0.0, empty.get("averageOccupancyPercent"));
        assertEquals("BOUND", m2.getStatus().get("module4Booking"));
    }
}
