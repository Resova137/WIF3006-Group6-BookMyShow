// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.module2.internal.FakeModules.FakeModule4;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static com.group6.bms.module2.internal.Module2SchedulingTest.DAY;
import static com.group6.bms.module2.internal.Module2SchedulingTest.GSC;
import static org.junit.jupiter.api.Assertions.*;

/** The m2: Gogo commands print readable results and never crash the shell. */
class Module2GogoCommandsTest {

    @Test
    void tcM206a_commandsPrintResultsAndRefusalsClearly() {
        HallOperationsServiceImpl m2 = Module2SchedulingTest.newModule2(Map.of());
        FakeModule4 m4 = new FakeModule4();
        m4.shows.add(FakeModules.show(1, "Dune: Part Two", GSC, DAY.atTime(14, 0), "1C"));
        m2.bindBookingService(m4);
        HallOperationsCommands cmd = new HallOperationsCommands();
        cmd.bindHall(m2);

        String out = capture(() -> {
            cmd.halls();
            cmd.schedule(1, DAY.toString());
            cmd.block(1, "1A", "MAINTENANCE");
            cmd.seatmap(1);
            cmd.price(1, "2A");
            cmd.check(1, DAY + "T15:00", 90);
            cmd.occupancy(1);
            cmd.block(1, "1C", "VIP");          // booked seat -> refused, no crash
            cmd.schedule(1, "not-a-date");      // bad input -> refused, no crash
        });

        assertTrue(out.contains("Hall 1 (Classic)"));
        assertTrue(out.contains("Show #1 | Dune: Part Two"));
        assertTrue(out.contains("Row 1: 1AM  1B.  1CX"), out);
        assertTrue(out.contains("Final price : RM 28.00"));
        assertTrue(out.contains("[CLASH]"));
        assertTrue(out.contains("Occupancy 9.1% (LOW)"), "1 booked / 11 sellable");
        assertTrue(out.contains("[REFUSED] SEAT_ALREADY_BOOKED"));
        assertTrue(out.contains("[REFUSED] INVALID_DATE"));
    }

    @Test
    void tcM206b_commandsDegradeWhenModule2ServiceIsGone() {
        HallOperationsCommands cmd = new HallOperationsCommands();
        String out = capture(() -> {
            cmd.status();
            cmd.seatmap(1);
        });
        assertTrue(out.contains("[DEGRADED] Module 2 HallOperationsService is UNAVAILABLE"));
    }

    private static String capture(Runnable body) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            body.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
