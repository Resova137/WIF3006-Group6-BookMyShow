package com.group6.bms.module3.internal;

import com.group6.bms.api.dto.BookingModels.*;
import org.junit.jupiter.api.*;

import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class Module3WaitlistTest {

    private NotificationAnalyticsServiceImpl service;
    private FakeModules.FakeBookingService m4;
    private String jdbcUrl;

    @BeforeEach
    void setUp() throws Exception {

        jdbcUrl = "jdbc:h2:mem:m3_waitlist_"
                + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";

        service = new NotificationAnalyticsServiceImpl();
        service.initializeDatabase(jdbcUrl);

        m4 = new FakeModules.FakeBookingService();

        m4.shows = List.of(
                createShow(1, false),
                createShow(2, true));

        FakeModules.inject(service, "bookingService", m4);
    }

    @AfterEach
    void tearDown() throws Exception {

        service.deactivate();

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement()) {

            stmt.execute("SHUTDOWN");
        }
    }

    private ShowInfo createShow(
            int showId, boolean available) {

        return new ShowInfo(
                showId,
                1,
                "Dune",
                1,
                "Hall 1",
                LocalDateTime.of(2027, 1, 10, 20, 0),
                48,
                List.of(
                        new SeatInfo(
                                "1A", "CLASSIC", 18,
                                available, false, false),

                        new SeatInfo(
                                "1B", "CLASSIC", 18,
                                available, false, false)));
    }

    private int countRows(String sql) throws Exception {

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement();
             var rs = stmt.executeQuery(sql)) {

            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    @Test
    void customerCanJoinSoldOutShow() {

        var result = service.joinWaitlist(1, 1);

        assertNotNull(result.get("waitlistId"));
        assertEquals(1, result.get("userId"));
        assertEquals(1, result.get("showId"));
        assertEquals("WAITING", result.get("status"));
        assertEquals(false, result.get("alreadyEnrolled"));
    }

    @Test
    void availableShowRejectsWaitlistEnrollment() {

        var ex = assertThrows(
                IllegalStateException.class,
                () -> service.joinWaitlist(1, 2));

        assertTrue(ex.getMessage().contains("SEATS_AVAILABLE"));
    }

    @Test
    void nonexistentShowIsRejected() {

        var ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.joinWaitlist(1, 999));

        assertTrue(ex.getMessage().contains("SHOW_NOT_FOUND"));
    }

    @Test
    void duplicateEnrollmentReturnsExistingEntry()
            throws Exception {

        var first = service.joinWaitlist(1, 1);
        var second = service.joinWaitlist(1, 1);

        assertEquals(
                first.get("waitlistId"),
                second.get("waitlistId"));

        assertEquals(true, second.get("alreadyEnrolled"));

        assertEquals(1, countRows(
                "SELECT COUNT(*) FROM m3_waitlist_entries"));
    }

    @Test
    void seatReleaseNotifiesCustomersInFifoOrder()
            throws Exception {

        service.joinWaitlist(1, 1);
        service.joinWaitlist(2, 1);
        service.joinWaitlist(3, 1);

        var alerts = service.notifyWaitlistOnSeatRelease(1, 2);

        assertEquals(2, alerts.size());

        assertEquals(1, alerts.get(0).get("userId"));
        assertEquals(2, alerts.get(1).get("userId"));

        assertEquals("SEAT_RELEASE",
                alerts.get(0).get("eventType"));

        assertEquals("SIMULATED_SENT",
                alerts.get(0).get("status"));

        assertEquals(1, countRows(
                """
                SELECT COUNT(*) FROM m3_waitlist_entries
                WHERE status = 'WAITING'
                """));

        assertEquals(2, countRows(
                """
                SELECT COUNT(*) FROM m3_waitlist_entries
                WHERE status = 'NOTIFIED'
                """));
    }

    @Test
    void zeroReleasedSeatsProducesNoAlerts() {

        service.joinWaitlist(1, 1);

        assertTrue(
                service.notifyWaitlistOnSeatRelease(1, 0)
                        .isEmpty());
    }

    @Test
    void customerCanRejoinAfterBeingNotified()
            throws Exception {

        var first = service.joinWaitlist(1, 1);

        service.notifyWaitlistOnSeatRelease(1, 1);

        var second = service.joinWaitlist(1, 1);

        assertNotEquals(
                first.get("waitlistId"),
                second.get("waitlistId"));

        assertEquals(false, second.get("alreadyEnrolled"));

        assertEquals(1,
                service.notifyWaitlistOnSeatRelease(1, 1).size());

        assertEquals(2, countRows(
                """
                SELECT COUNT(*) FROM m3_waitlist_entries
                WHERE status = 'NOTIFIED'
                """));
    }

    @Test
    void concurrentEnrollmentCreatesOnlyOneWaitingEntry()
            throws Exception {

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Map<String, Object>> task = () -> {
            ready.countDown();
            start.await();
            return service.joinWaitlist(1, 1);
        };

        try {

            var first = pool.submit(task);
            var second = pool.submit(task);

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            var a = first.get(5, TimeUnit.SECONDS);
            var b = second.get(5, TimeUnit.SECONDS);

            assertEquals(
                    a.get("waitlistId"),
                    b.get("waitlistId"));

            assertNotEquals(
                    a.get("alreadyEnrolled"),
                    b.get("alreadyEnrolled"));

            assertEquals(1, countRows(
                    """
                    SELECT COUNT(*) FROM m3_waitlist_entries
                    WHERE status = 'WAITING'
                    """));

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentSeatReleaseDoesNotDuplicateNotifications()
            throws Exception {

        service.joinWaitlist(1, 1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<List<Map<String, Object>>> task = () -> {
            ready.countDown();
            start.await();
            return service.notifyWaitlistOnSeatRelease(1, 1);
        };

        try {

            var first = pool.submit(task);
            var second = pool.submit(task);

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int totalAlerts =
                    first.get(5, TimeUnit.SECONDS).size()
                    + second.get(5, TimeUnit.SECONDS).size();

            assertEquals(1, totalAlerts);

            assertEquals(1, countRows(
                    """
                    SELECT COUNT(*) FROM m3_notification_logs
                    WHERE event_type = 'SEAT_RELEASE'
                    """));

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void failedNotificationRollsBackWaitlistStatus()
            throws Exception {

        service.joinWaitlist(1, 1);

        // Deliberately force notification insertion to fail.
        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement()) {

            stmt.execute("""
                    ALTER TABLE m3_notification_logs
                    ADD CONSTRAINT reject_seat_release
                    CHECK (event_type <> 'SEAT_RELEASE')
                    """);
        }

        assertThrows(
                IllegalStateException.class,
                () -> service.notifyWaitlistOnSeatRelease(1, 1));

        assertEquals(1, countRows(
                """
                SELECT COUNT(*) FROM m3_waitlist_entries
                WHERE status = 'WAITING'
                """));

        assertEquals(0, countRows(
                "SELECT COUNT(*) FROM m3_notification_logs"));

        // Remove the failure condition and retry.
        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement()) {

            stmt.execute("""
                    ALTER TABLE m3_notification_logs
                    DROP CONSTRAINT reject_seat_release
                    """);
        }

        assertEquals(1,
                service.notifyWaitlistOnSeatRelease(1, 1).size());
    }

    @Test
    void missingModule4RejectsEnrollment() throws Exception {

        FakeModules.inject(service, "bookingService", null);

        var ex = assertThrows(
                IllegalStateException.class,
                () -> service.joinWaitlist(1, 1));

        assertTrue(ex.getMessage()
                .contains("BOOKING_DATA_UNAVAILABLE"));
    }
}
