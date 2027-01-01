package com.group6.bms.module4.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module4.BookingLifecycleService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BookingLifecycleServiceImplTest {

    private static final String JDBC_URL = "jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1";

    private BookingLifecycleServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        resetDatabase();
        service = new BookingLifecycleServiceImpl();
        service.activate(Map.of());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (service != null) {
            service.deactivate();
            service = null;
        }
        resetDatabase();
    }

    private void resetDatabase() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL(JDBC_URL);
        ds.setUser("sa");
        ds.setPassword("");
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
    }

    @Test
    void dtoBackwardCompatibleConstructorsAndDefaultInterfaceMethodWork() {
        LocalDateTime showDt = LocalDateTime.of(2026, 12, 30, 19, 30);
        ShowInfo legacyShow = new ShowInfo(1, "Dune: Part Two", "GSC Mid Valley Megamall", showDt, 48L, List.of());
        assertEquals(0, legacyShow.movieId());
        assertEquals(0, legacyShow.theaterId());
        assertEquals("Dune: Part Two", legacyShow.movieName());
        assertEquals("GSC Mid Valley Megamall", legacyShow.theaterName());

        ShowInfo fullShow = new ShowInfo(1, 7, "Dune: Part Two", 3, "GSC Mid Valley Megamall", showDt, 48L, List.of());
        assertEquals(7, fullShow.movieId());
        assertEquals(3, fullShow.theaterId());

        CheckoutReceipt legacy18 = new CheckoutReceipt(
                "BMS-18", "HOLD-18", 1, 1, "Dune: Part Two", List.of("1A"),
                new BigDecimal("18.00"), "None", new BigDecimal("0.00"), false, null, new BigDecimal("0.00"),
                new BigDecimal("18.00"), "CARD", "SIM-18", "SANDBOX", "QR-18", "CONFIRMED");
        assertEquals(0, legacy18.pointsRedeemed());
        assertEquals(0, BigDecimal.ZERO.compareTo(legacy18.loyaltyDiscountAmount()));
        assertNull(legacy18.createdAt());
        assertNull(legacy18.cancelledAt());

        CheckoutReceipt legacy20 = new CheckoutReceipt(
                "BMS-20", "HOLD-20", 1, 1, "Dune: Part Two", List.of("1A"),
                new BigDecimal("18.00"), "None", new BigDecimal("0.00"), false, null, new BigDecimal("5.00"),
                200, new BigDecimal("5.00"),
                new BigDecimal("13.00"), "CARD", "SIM-20", "SANDBOX", "QR-20", "CONFIRMED");
        assertEquals(200, legacy20.pointsRedeemed());
        assertEquals(0, new BigDecimal("5.00").compareTo(legacy20.loyaltyDiscountAmount()));
        assertNull(legacy20.createdAt());
        assertNull(legacy20.cancelledAt());

        LocalDateTime created = LocalDateTime.of(2026, 12, 28, 12, 0);
        LocalDateTime cancelled = LocalDateTime.of(2026, 12, 28, 13, 0);
        CheckoutReceipt full22 = new CheckoutReceipt(
                "BMS-22", "HOLD-22", 1, 1, "Dune: Part Two", List.of("1A"),
                new BigDecimal("18.00"), "None", new BigDecimal("0.00"), false, null, new BigDecimal("0.00"),
                0, new BigDecimal("0.00"),
                new BigDecimal("18.00"), "CARD", "SIM-22", "SANDBOX", "QR-22", "CANCELLED",
                created, cancelled);
        assertEquals(created, full22.createdAt());
        assertEquals(cancelled, full22.cancelledAt());

        CancelReceipt legacy10 = new CancelReceipt(
                "BMS-C10", "CANCELLED", 48L, ">=24h (80% refund)", 80,
                new BigDecimal("18.00"), new BigDecimal("14.40"), "REFUND-10", List.of("1A"), true);
        assertFalse(legacy10.cinemaInitiated());
        assertNull(legacy10.cancelledAt());

        CancelReceipt legacy11 = new CancelReceipt(
                "BMS-C11", "CANCELLED", 1L, "Cinema-initiated cancellation (100% full refund)", 100, true,
                new BigDecimal("18.00"), new BigDecimal("18.00"), "REFUND-11", List.of("1A"), true);
        assertTrue(legacy11.cinemaInitiated());
        assertNull(legacy11.cancelledAt());

        CancelReceipt full12 = new CancelReceipt(
                "BMS-C12", "CANCELLED", 48L, ">=24h (80% refund)", 80, false,
                new BigDecimal("18.00"), new BigDecimal("14.40"), "REFUND-12", List.of("1A"), true, cancelled);
        assertEquals(cancelled, full12.cancelledAt());

        BookingLifecycleService bareDefault = new BookingLifecycleService() {
            @Override public SeatHoldDto createSeatHold(int u, int s, List<String> seats, Long ttl) { throw new UnsupportedOperationException(); }
            @Override public SeatHoldDto getSeatHold(String t) { throw new UnsupportedOperationException(); }
            @Override public SeatHoldDto releaseSeatHold(String t) { throw new UnsupportedOperationException(); }
            @Override public int expireStaleHolds() { return 0; }
            @Override public PromoCheckResult validatePromo(String c, BigDecimal sub, boolean combo) { throw new UnsupportedOperationException(); }
            @Override public CheckoutReceipt checkout(String t, String m, String d, String p, Map<String, Integer> c, int pts) { throw new UnsupportedOperationException(); }
            @Override public CancelReceipt cancelBooking(String ref, String reason, boolean cinema) { throw new UnsupportedOperationException(); }
            @Override public List<ShowInfo> listShows() { return List.of(); }
            @Override public List<ConcessionDto> listConcessions() { return List.of(); }
            @Override public List<CheckoutReceipt> listBookings() { return List.of(); }
            @Override public PolicySnapshot getPolicy() { throw new UnsupportedOperationException(); }
        };
        assertFalse(bareDefault.updateShowDateTime(1, showDt));
        assertFalse(bareDefault.updateShowDateTime(1, null));
    }

    @Test
    void listShowsPopulatesMovieIdAndTheaterId() {
        List<ShowInfo> shows = service.listShows();
        assertEquals(3, shows.size());

        ShowInfo show1 = shows.stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
        ShowInfo show2 = shows.stream().filter(s -> s.showId() == 2).findFirst().orElseThrow();
        ShowInfo show3 = shows.stream().filter(s -> s.showId() == 3).findFirst().orElseThrow();

        assertEquals(1, show1.movieId());
        assertEquals(1, show1.theaterId());
        assertEquals(1, show2.movieId());
        assertEquals(1, show2.theaterId());
        assertEquals(2, show3.movieId());
        assertEquals(1, show3.theaterId());
    }

    @Test
    void checkoutAndCancelPopulateCreatedAtAndCancelledAtAcrossListBookings() {
        LocalDateTime beforeCheckout = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(1);
        SeatHoldDto hold = service.createSeatHold(1, 1, List.of("1A"), 60L);
        CheckoutReceipt receipt = service.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of());
        LocalDateTime afterCheckout = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(1);

        assertNotNull(receipt.createdAt());
        assertFalse(receipt.createdAt().isBefore(beforeCheckout));
        assertFalse(receipt.createdAt().isAfter(afterCheckout));
        assertNull(receipt.cancelledAt());

        CheckoutReceipt listedConfirmed = service.listBookings().stream()
                .filter(b -> b.bookingReference().equals(receipt.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals("CONFIRMED", listedConfirmed.status());
        assertEquals(receipt.createdAt(), listedConfirmed.createdAt());
        assertNull(listedConfirmed.cancelledAt());

        LocalDateTime beforeCancel = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(1);
        CancelReceipt cancel = service.cancelBooking(receipt.bookingReference(), "Customer changed plans");
        LocalDateTime afterCancel = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(1);

        assertNotNull(cancel.cancelledAt());
        assertFalse(cancel.cancelledAt().isBefore(beforeCancel));
        assertFalse(cancel.cancelledAt().isAfter(afterCancel));
        assertFalse(cancel.cancelledAt().isBefore(receipt.createdAt()));

        CheckoutReceipt listedCancelled = service.listBookings().stream()
                .filter(b -> b.bookingReference().equals(receipt.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals("CANCELLED", listedCancelled.status());
        assertEquals(receipt.createdAt(), listedCancelled.createdAt());
        assertEquals(cancel.cancelledAt(), listedCancelled.cancelledAt());

        // Duplicate cancellation must be rejected without mutating the recorded cancelledAt timestamp
        IllegalStateException duplicate = assertThrows(IllegalStateException.class,
                () -> service.cancelBooking(receipt.bookingReference(), "Duplicate cancel"));
        assertTrue(duplicate.getMessage().contains("BOOKING_ALREADY_CANCELLED"));
        CheckoutReceipt afterDuplicate = service.listBookings().stream()
                .filter(b -> b.bookingReference().equals(receipt.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals(cancel.cancelledAt(), afterDuplicate.cancelledAt());
    }

    @Test
    void updateShowDateTimeValidatesNullAndReturnsFalseForUnknownShows() {
        IllegalArgumentException nullEx = assertThrows(IllegalArgumentException.class,
                () -> service.updateShowDateTime(1, null));
        assertTrue(nullEx.getMessage().contains("INVALID_SHOW_DATETIME"));

        LocalDateTime future = LocalDateTime.now().plusHours(10).truncatedTo(ChronoUnit.SECONDS);
        assertFalse(service.updateShowDateTime(999, future));
        assertFalse(service.updateShowDateTime(0, future));
        assertFalse(service.updateShowDateTime(-5, future));
        assertFalse(service.updateShowDateTime(1001, future));
    }

    @Test
    void updateShowDateTimeUpdatesListShowsAndRefundTiersImmediately() {
        // Book Show #1 (originally +48h -> 80% refund tier)
        SeatHoldDto hold1 = service.createSeatHold(1, 1, List.of("1B"), 60L);
        CheckoutReceipt booking1 = service.checkout(hold1.holdToken(), "CARD", "VISA-4242", null, Map.of());

        // Reschedule Show #1 to +6h 5m -> immediately enters 50% refund tier
        LocalDateTime movedTo6h = LocalDateTime.now().plusHours(6).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(1, movedTo6h));
        // Updating an existing show to the same timestamp remains true
        assertTrue(service.updateShowDateTime(1, movedTo6h));

        ShowInfo updatedShow1 = service.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
        assertEquals(movedTo6h, updatedShow1.showDateTime());
        assertEquals(6L, updatedShow1.hoursUntilShow());

        CancelReceipt cancel1 = service.cancelBooking(booking1.bookingReference(), "Rescheduled closer");
        assertEquals(50, cancel1.refundPercent());
        assertEquals(0, new BigDecimal("9.00").compareTo(cancel1.refundAmount()));
        assertNotNull(cancel1.cancelledAt());

        // Book Show #3 (originally +1h -> 0% refund tier) and move it out to +48h -> immediately enters 80% refund tier
        SeatHoldDto hold3 = service.createSeatHold(2, 3, List.of("1A"), 60L);
        CheckoutReceipt booking3 = service.checkout(hold3.holdToken(), "FPX", "FPX-MBB", null, Map.of());

        LocalDateTime movedTo48h = LocalDateTime.now().plusHours(48).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(3, movedTo48h));
        ShowInfo updatedShow3 = service.listShows().stream().filter(s -> s.showId() == 3).findFirst().orElseThrow();
        assertEquals(movedTo48h, updatedShow3.showDateTime());
        assertEquals(48L, updatedShow3.hoursUntilShow());

        CancelReceipt cancel3 = service.cancelBooking(booking3.bookingReference(), "Rescheduled further out");
        assertEquals(80, cancel3.refundPercent());
        assertEquals(0, new BigDecimal("14.40").compareTo(cancel3.refundAmount()));
        assertNotNull(cancel3.cancelledAt());

        // Book Show #2 (originally +6h -> 50% tier) and move it inside <2h -> immediately enters 0% refund tier
        SeatHoldDto hold2 = service.createSeatHold(3, 2, List.of("1C"), 60L);
        CheckoutReceipt booking2 = service.checkout(hold2.holdToken(), "EWALLET", "TNG-88", null, Map.of());

        LocalDateTime movedTo30m = LocalDateTime.now().plusMinutes(30).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(2, movedTo30m));
        CancelReceipt cancel2 = service.cancelBooking(booking2.bookingReference(), "Rescheduled imminent");
        assertEquals(0, cancel2.refundPercent());
        assertEquals(0, new BigDecimal("0.00").compareTo(cancel2.refundAmount()));

        // Moving a booked show into the past clamps hoursUntilShow/hoursBeforeShow to 0 and evaluates 0% refund cleanly
        SeatHoldDto pastHold = service.createSeatHold(4, 2, List.of("1D"), 60L);
        CheckoutReceipt pastBooking = service.checkout(pastHold.holdToken(), "CARD", "VISA-4242", null, Map.of());

        LocalDateTime movedToPast = LocalDateTime.now().minusHours(2).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(2, movedToPast));
        ShowInfo pastShow2 = service.listShows().stream().filter(s -> s.showId() == 2).findFirst().orElseThrow();
        assertEquals(movedToPast, pastShow2.showDateTime());
        assertEquals(0L, pastShow2.hoursUntilShow());

        CancelReceipt pastCancel = service.cancelBooking(pastBooking.bookingReference(), "Past show cancel");
        assertEquals(0L, pastCancel.hoursBeforeShow());
        assertEquals(0, pastCancel.refundPercent());
        assertEquals(0, new BigDecimal("0.00").compareTo(pastCancel.refundAmount()));
        assertNotNull(pastCancel.cancelledAt());
    }

    @Test
    void updateShowDateTimeTruncatesSubMicrosecondPrecisionSyncsConfirmedOrdersAndCinemaCancelSetsCancelledAt() throws Exception {
        // 1. Sub-microsecond nanos must truncate to MICROS instead of rounding forward across hour boundaries
        LocalDateTime boundaryInput = LocalDateTime.of(2026, 12, 31, 19, 59, 59, 999_999_900);
        assertTrue(service.updateShowDateTime(1, boundaryInput));
        ShowInfo boundaryShow = service.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
        assertEquals(LocalDateTime.of(2026, 12, 31, 19, 59, 59, 999_999_000), boundaryShow.showDateTime());
        assertEquals(19, boundaryShow.showDateTime().getHour());

        // 2. Book two seats on Show #1; cancel one (cinemaInitiated=true -> 100% refund + cancelledAt), keep one CONFIRMED
        LocalDateTime initialShowTime = LocalDateTime.now().plusHours(48).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(1, initialShowTime));

        SeatHoldDto holdA = service.createSeatHold(1, 1, List.of("1A"), 60L);
        CheckoutReceipt confirmedOrder = service.checkout(holdA.holdToken(), "CARD", "VISA-4242", null, Map.of());

        SeatHoldDto holdB = service.createSeatHold(2, 1, List.of("1B"), 60L);
        CheckoutReceipt cancelledOrder = service.checkout(holdB.holdToken(), "FPX", "FPX-MBB", null, Map.of());

        CancelReceipt cinemaCancel = service.cancelBooking(cancelledOrder.bookingReference(), "Cinema maintenance", true);
        assertTrue(cinemaCancel.cinemaInitiated());
        assertEquals(100, cinemaCancel.refundPercent());
        assertEquals(0, new BigDecimal("18.00").compareTo(cinemaCancel.refundAmount()));
        assertNotNull(cinemaCancel.cancelledAt());

        CheckoutReceipt listedCinemaCancel = service.listBookings().stream()
                .filter(b -> b.bookingReference().equals(cancelledOrder.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals("CANCELLED", listedCinemaCancel.status());
        assertEquals(cinemaCancel.cancelledAt(), listedCinemaCancel.cancelledAt());

        // 3. Reschedule Show #1: CONFIRMED order's booking_orders.show_datetime updates atomically,
        //    while already-CANCELLED order retains its historical show_datetime snapshot
        LocalDateTime rescheduled = LocalDateTime.now().plusHours(6).plusMinutes(5).withNano(123_456_789);
        LocalDateTime expectedStored = rescheduled.truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(1, rescheduled));

        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL(JDBC_URL);
        ds.setUser("sa");
        ds.setPassword("");
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT show_datetime FROM booking_orders WHERE booking_reference = ?")) {
            ps.setString(1, confirmedOrder.bookingReference());
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(expectedStored, rs.getTimestamp(1).toLocalDateTime(),
                        "Active CONFIRMED booking must stay in sync with rescheduled show_datetime");
            }

            ps.setString(1, cancelledOrder.bookingReference());
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(initialShowTime, rs.getTimestamp(1).toLocalDateTime(),
                        "Already-CANCELLED booking must preserve its historical show_datetime");
            }
        }
    }

    @Test
    void updateShowDateTimeRemainsConsistentUnderConcurrentBookingAndCancellationContention() throws Exception {
        LocalDateTime tierHighTime = LocalDateTime.now().plusHours(48).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime tierMidTime = LocalDateTime.now().plusHours(6).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        // Align Show #1 with tierHighTime before releasing threads so early listShows() reads never observe setUp()'s earlier seed timestamp
        assertTrue(service.updateShowDateTime(1, tierHighTime));

        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicInteger rescheduleCount = new AtomicInteger(0);
        AtomicInteger readerCycles = new AtomicInteger(0);
        AtomicInteger nonEmptyBookingReads = new AtomicInteger(0);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        List<CancelReceipt> cancelReceipts = new CopyOnWriteArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            // Thread 1: continuously toggles Show #1 between +48h (80%) and +6h (50%)
            pool.submit(() -> {
                ready.countDown();
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS), "Rescheduler thread timed out waiting for start latch");
                    int i = 0;
                    while (!stop.get()) {
                        assertTrue(service.updateShowDateTime(1, (i++ % 2 == 0) ? tierMidTime : tierHighTime));
                        rescheduleCount.incrementAndGet();
                    }
                } catch (Throwable t) {
                    errors.add(t);
                }
            });

            // Thread 2: continuously reads listShows() and lock-free listBookings() under contention
            pool.submit(() -> {
                ready.countDown();
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS), "Reader thread timed out waiting for start latch");
                    while (!stop.get()) {
                        ShowInfo s1 = service.listShows().stream()
                                .filter(s -> s.showId() == 1).findFirst().orElseThrow();
                        assertEquals(1, s1.movieId());
                        assertEquals(1, s1.theaterId());
                        if (s1.showDateTime().equals(tierHighTime)) {
                            assertEquals(48L, s1.hoursUntilShow());
                        } else {
                            assertEquals(tierMidTime, s1.showDateTime());
                            assertEquals(6L, s1.hoursUntilShow());
                        }

                        List<CheckoutReceipt> bookings = service.listBookings();
                        if (!bookings.isEmpty()) {
                            nonEmptyBookingReads.incrementAndGet();
                        }
                        for (CheckoutReceipt b : bookings) {
                            assertNotNull(b.createdAt());
                            if ("CANCELLED".equals(b.status())) {
                                assertNotNull(b.cancelledAt());
                                assertFalse(b.cancelledAt().isBefore(b.createdAt()));
                            } else {
                                assertEquals("CONFIRMED", b.status());
                                assertNull(b.cancelledAt());
                            }
                        }
                        readerCycles.incrementAndGet();
                    }
                } catch (Throwable t) {
                    errors.add(t);
                }
            });

            // Threads 3 & 4: repeatedly hold -> checkout -> cancel disjoint seats on Show #1
            List<String> workerSeats = List.of("1D", "1E");
            for (int w = 0; w < workerSeats.size(); w++) {
                final int userId = w + 1;
                final String seatNo = workerSeats.get(w);
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        assertTrue(start.await(5, TimeUnit.SECONDS), "Booking worker timed out waiting for start latch");
                        for (int iter = 0; iter < 15; iter++) {
                            SeatHoldDto hold = service.createSeatHold(userId, 1, List.of(seatNo), 60L);
                            CheckoutReceipt checkout = service.checkout(
                                    hold.holdToken(), "CARD", "VISA-4242", null, Map.of());
                            assertNotNull(checkout.createdAt());
                            assertNull(checkout.cancelledAt());

                            CancelReceipt cancel = service.cancelBooking(
                                    checkout.bookingReference(), "Concurrent race iter " + iter);
                            assertNotNull(cancel.cancelledAt());
                            assertFalse(cancel.cancelledAt().isBefore(checkout.createdAt()));
                            if (cancel.hoursBeforeShow() == 48L) {
                                assertEquals(80, cancel.refundPercent());
                                assertEquals(0, new BigDecimal("14.40").compareTo(cancel.refundAmount()));
                            } else {
                                assertEquals(6L, cancel.hoursBeforeShow());
                                assertEquals(50, cancel.refundPercent());
                                assertEquals(0, new BigDecimal("9.00").compareTo(cancel.refundAmount()));
                            }
                            cancelReceipts.add(cancel);
                        }
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                });
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            // Wait until all 30 checkout/cancel cycles AND at least one reschedule + non-empty booking read complete
            long deadline = System.currentTimeMillis() + 15_000;
            while ((cancelReceipts.size() < 30 || rescheduleCount.get() < 1 || nonEmptyBookingReads.get() < 1)
                    && errors.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25);
            }
            stop.set(true);
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }

        assertTrue(errors.isEmpty(), () -> "Unexpected concurrency errors: " + errors);
        assertEquals(30, cancelReceipts.size(), "All 30 concurrent checkout+cancel cycles must succeed");
        assertTrue(rescheduleCount.get() > 0, "Rescheduler thread must execute at least once under contention");
        assertTrue(readerCycles.get() > 0, "Reader thread must execute at least once under contention");
        assertTrue(nonEmptyBookingReads.get() > 0, "Reader thread must verify non-empty listBookings() rows");
        List<CheckoutReceipt> allBookings = new ArrayList<>(service.listBookings());
        assertEquals(30, allBookings.size());
        for (CheckoutReceipt b : allBookings) {
            assertEquals("CANCELLED", b.status());
            assertNotNull(b.createdAt());
            assertNotNull(b.cancelledAt());
            assertFalse(b.cancelledAt().isBefore(b.createdAt()));
        }
    }

    @Test
    void idempotentSchemaMigrationAddsTheaterIdAndCancelledAtToLegacyTables() throws Exception {
        // Tear down default seeded instance and simulate a pre-migration H2 database
        service.deactivate();
        resetDatabase();

        LocalDateTime legacyShowTime = LocalDateTime.now().plusHours(48).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime legacyCreatedAt = LocalDateTime.now().minusHours(2).truncatedTo(ChronoUnit.MICROS);

        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL(JDBC_URL);
        ds.setUser("sa");
        ds.setPassword("");
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE shows (
                        id INT PRIMARY KEY,
                        movie_name VARCHAR(120) NOT NULL,
                        theater_name VARCHAR(120) NOT NULL,
                        show_datetime TIMESTAMP NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE show_seats (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        show_id INT NOT NULL,
                        seat_no VARCHAR(16) NOT NULL,
                        seat_type VARCHAR(16) NOT NULL,
                        price INT NOT NULL,
                        is_available BOOLEAN NOT NULL,
                        is_food_attached BOOLEAN NOT NULL,
                        UNIQUE (show_id, seat_no)
                    )""");
            st.execute("""
                    CREATE TABLE booking_orders (
                        booking_reference VARCHAR(40) PRIMARY KEY,
                        hold_token VARCHAR(64) NOT NULL,
                        user_id INT NOT NULL,
                        show_id INT NOT NULL,
                        movie_name VARCHAR(120) NOT NULL,
                        show_datetime TIMESTAMP NOT NULL,
                        seat_numbers VARCHAR(255) NOT NULL,
                        seat_subtotal DECIMAL(10,2) NOT NULL,
                        combo_summary VARCHAR(255) NOT NULL,
                        combo_total DECIMAL(10,2) NOT NULL,
                        food_attached BOOLEAN NOT NULL,
                        promo_code VARCHAR(40),
                        discount_amount DECIMAL(10,2) NOT NULL,
                        total_paid DECIMAL(10,2) NOT NULL,
                        payment_method VARCHAR(20) NOT NULL,
                        payment_reference VARCHAR(64) NOT NULL,
                        qr_payload VARCHAR(512) NOT NULL,
                        status VARCHAR(20) NOT NULL,
                        refund_percent INT,
                        refund_amount DECIMAL(10,2),
                        refund_reference VARCHAR(64),
                        created_at TIMESTAMP NOT NULL
                    )""");
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO shows (id, movie_name, theater_name, show_datetime) VALUES (10, 'Legacy Film', 'Legacy Hall', ?)")) {
                ps.setTimestamp(1, Timestamp.valueOf(legacyShowTime));
                ps.executeUpdate();
            }
            st.execute("INSERT INTO show_seats (show_id, seat_no, seat_type, price, is_available, is_food_attached) VALUES (10, '1A', 'CLASSIC', 18, FALSE, FALSE)");
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO booking_orders (booking_reference, hold_token, user_id, show_id, movie_name, show_datetime, " +
                    "seat_numbers, seat_subtotal, combo_summary, combo_total, food_attached, promo_code, discount_amount, " +
                    "total_paid, payment_method, payment_reference, qr_payload, status, created_at) " +
                    "VALUES ('BMS-LEGACY-1', 'HOLD-LEG', 1, 10, 'Legacy Film', ?, '1A', 18.00, 'None', 0.00, FALSE, NULL, 0.00, " +
                    "18.00, 'CARD', 'SIM-LEG', 'QR-LEG', 'CONFIRMED', ?)")) {
                ps.setTimestamp(1, Timestamp.valueOf(legacyShowTime));
                ps.setTimestamp(2, Timestamp.valueOf(legacyCreatedAt));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO booking_orders (booking_reference, hold_token, user_id, show_id, movie_name, show_datetime, " +
                    "seat_numbers, seat_subtotal, combo_summary, combo_total, food_attached, promo_code, discount_amount, " +
                    "total_paid, payment_method, payment_reference, qr_payload, status, refund_percent, refund_amount, refund_reference, created_at) " +
                    "VALUES ('BMS-LEGACY-CANCELLED', 'HOLD-LEG-2', 2, 10, 'Legacy Film', ?, '1B', 18.00, 'None', 0.00, FALSE, NULL, 0.00, " +
                    "18.00, 'CARD', 'SIM-LEG-2', 'QR-LEG-2', 'CANCELLED', 80, 14.40, 'REF-LEG', ?)")) {
                ps.setTimestamp(1, Timestamp.valueOf(legacyShowTime));
                ps.setTimestamp(2, Timestamp.valueOf(legacyCreatedAt));
                ps.executeUpdate();
            }
        }

        // Activating BookingLifecycleServiceImpl twice must migrate legacy tables idempotently without losing existing rows
        service = new BookingLifecycleServiceImpl();
        service.activate(Map.of());
        service.deactivate();
        service = new BookingLifecycleServiceImpl();
        service.activate(Map.of());

        List<ShowInfo> shows = service.listShows();
        assertEquals(1, shows.size());
        ShowInfo migratedShow = shows.get(0);
        assertEquals(10, migratedShow.showId());
        assertEquals(1, migratedShow.movieId());
        assertEquals(1, migratedShow.theaterId());

        CheckoutReceipt migratedBooking = service.listBookings().stream()
                .filter(b -> "BMS-LEGACY-1".equals(b.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals(legacyCreatedAt, migratedBooking.createdAt());
        assertNull(migratedBooking.cancelledAt());

        CheckoutReceipt legacyCancelled = service.listBookings().stream()
                .filter(b -> "BMS-LEGACY-CANCELLED".equals(b.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals("CANCELLED", legacyCancelled.status());
        assertEquals(legacyCreatedAt, legacyCancelled.createdAt());
        assertNull(legacyCancelled.cancelledAt(), "Pre-migration cancelled rows without cancelled_at must deserialize as null cleanly");

        LocalDateTime rescheduled = LocalDateTime.now().plusHours(6).plusMinutes(5).truncatedTo(ChronoUnit.MICROS);
        assertTrue(service.updateShowDateTime(10, rescheduled));

        CancelReceipt cancelled = service.cancelBooking("BMS-LEGACY-1", "Post-migration cancel");
        assertEquals(50, cancelled.refundPercent());
        assertNotNull(cancelled.cancelledAt());

        CheckoutReceipt afterCancel = service.listBookings().stream()
                .filter(b -> "BMS-LEGACY-1".equals(b.bookingReference()))
                .findFirst().orElseThrow();
        assertEquals("CANCELLED", afterCancel.status());
        assertEquals(legacyCreatedAt, afterCancel.createdAt());
        assertEquals(cancelled.cancelledAt(), afterCancel.cancelledAt());
    }
}
