package com.group6.bms.module3.internal;

import com.group6.bms.api.dto.BookingModels.*;
import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Module3TrendsTest {

    private NotificationAnalyticsServiceImpl service;
    private FakeModules.FakeBookingService m4;

    private static final LocalDate TEST_DATE =
            LocalDate.of(2027, 1, 5);

    @BeforeEach
    void setUp() throws Exception {

        service = new NotificationAnalyticsServiceImpl();
        m4 = new FakeModules.FakeBookingService();

        m4.shows = List.of(
                show(1, 20),
                show(2, 15));

        m4.bookings = List.of(
                booking("B001", 1, "CONFIRMED",
                        TEST_DATE, null),

                booking("B002", 1, "CONFIRMED",
                        TEST_DATE, null),

                booking("B003", 1, "CANCELLED",
                        TEST_DATE, TEST_DATE.plusDays(1)),

                booking("B004", 2, "CONFIRMED",
                        TEST_DATE.plusDays(1), null),

                booking("B005", 2, "CANCELLED",
                        TEST_DATE.plusDays(1),
                        TEST_DATE.plusDays(2)));

        FakeModules.inject(service, "bookingService", m4);
    }

    private ShowInfo show(int showId, int hour) {

        return new ShowInfo(
                showId,
                showId,
                "Movie " + showId,
                showId,
                "Hall " + showId,
                TEST_DATE.plusDays(5).atTime(hour, 0),
                48,
                List.of());
    }

    private CheckoutReceipt booking(
            String reference,
            int showId,
            String status,
            LocalDate createdDate,
            LocalDate cancelledDate) {

        BigDecimal paid = new BigDecimal("18.00");

        return new CheckoutReceipt(
                reference,
                "HOLD-" + reference,
                1,
                showId,
                "Movie " + showId,
                List.of("1A"),
                paid,
                "",
                BigDecimal.ZERO,
                false,
                null,
                BigDecimal.ZERO,
                0,
                BigDecimal.ZERO,
                paid,
                "CARD",
                "VISA-4242",
                "[SIMULATED / SANDBOX]",
                "QR-" + reference,
                status,
                createdDate == null
                        ? null : createdDate.atTime(10, 0),
                cancelledDate == null
                        ? null : cancelledDate.atTime(12, 0));
    }

    private void assertCount(long expected, Object actual) {

        assertEquals(
                expected,
                ((Number) actual).longValue());
    }

    @Test
    void peakHourUsesHighestBookingDemand() {

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertEquals("OK", result.get("status"));
        assertEquals("20:00", result.get("peakHour"));

        Map<?, ?> demand =
                (Map<?, ?>) result.get("demandByHour");

        assertCount(3, demand.get("20:00"));
        assertCount(2, demand.get("15:00"));
    }

    @Test
    void cancellationRateIsCalculatedCorrectly() {

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertCount(5, result.get("totalOrdersAnalyzed"));
        assertCount(2, result.get("cancelledOrders"));

        assertEquals(
                40.0,
                ((Number) result.get(
                        "cancellationRatePercent")).doubleValue(),
                0.001);
    }

    @Test
    void cancellationsAreGroupedByActualCancellationDate() {

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        Map<?, ?> cancellations =
                (Map<?, ?>) result.get("cancellationsByDate");

        assertCount(1, cancellations.get(
                TEST_DATE.plusDays(1).toString()));

        assertCount(1, cancellations.get(
                TEST_DATE.plusDays(2).toString()));

        assertFalse(cancellations.containsKey(
                TEST_DATE.toString()));
    }

    @Test
    void dateFilterUsesBookingCreationDate() {

        var result =
                service.getDemandAndCancellationTrends(
                        TEST_DATE, TEST_DATE);

        assertCount(3, result.get("totalOrdersAnalyzed"));
        assertCount(1, result.get("cancelledOrders"));

        assertEquals("20:00", result.get("peakHour"));

        assertEquals(
                33.33,
                ((Number) result.get(
                        "cancellationRatePercent")).doubleValue(),
                0.001);
    }

    @Test
    void rescheduledShowUsesUpdatedShowTime() {

        var before =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertEquals("20:00", before.get("peakHour"));

        // Simulate Module 4 exposing the updated show time.
        m4.shows = List.of(
                show(1, 22),
                show(2, 15));

        var after =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertEquals("22:00", after.get("peakHour"));

        Map<?, ?> demand =
                (Map<?, ?>) after.get("demandByHour");

        assertFalse(demand.containsKey("20:00"));
        assertCount(3, demand.get("22:00"));
    }

    @Test
    void equalDemandSelectsEarlierHour() {

        m4.bookings = List.of(
                booking("B001", 1, "CONFIRMED",
                        TEST_DATE, null),

                booking("B002", 2, "CONFIRMED",
                        TEST_DATE, null));

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertEquals("15:00", result.get("peakHour"));
    }

    @Test
    void emptyBookingsReturnZeroMetrics() {

        m4.bookings = List.of();

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertCount(0, result.get("totalOrdersAnalyzed"));
        assertCount(0, result.get("cancelledOrders"));

        assertEquals("N/A", result.get("peakHour"));

        assertEquals(
                0.0,
                ((Number) result.get(
                        "cancellationRatePercent")).doubleValue(),
                0.001);

        assertTrue(
                ((Map<?, ?>) result.get("demandByHour"))
                        .isEmpty());
    }

    @Test
    void missingShowTimeIsHandledSafely() {

        m4.shows = List.of();

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertCount(5, result.get("totalOrdersAnalyzed"));
        assertCount(5, result.get("missingShowTimeCount"));

        assertEquals("N/A", result.get("peakHour"));
    }

    @Test
    void missingCancellationTimestampIsHandledSafely() {

        m4.bookings = List.of(
                booking("B001", 1, "CANCELLED",
                        TEST_DATE, null));

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertCount(1, result.get("cancelledOrders"));

        assertCount(
                1, result.get("missingCancellationTimeCount"));

        assertTrue(
                ((Map<?, ?>) result.get("cancellationsByDate"))
                        .isEmpty());

        assertEquals(
                100.0,
                ((Number) result.get(
                        "cancellationRatePercent")).doubleValue(),
                0.001);
    }

    @Test
    void legacyBookingWithoutCreatedAtIsExcludedFromDateFilter() {

        m4.bookings = List.of(
                booking("B001", 1, "CONFIRMED",
                        null, null));

        var unfiltered =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertCount(1, unfiltered.get("totalOrdersAnalyzed"));

        var filtered =
                service.getDemandAndCancellationTrends(
                        TEST_DATE, TEST_DATE);

        assertCount(0, filtered.get("totalOrdersAnalyzed"));
    }

    @Test
    void invalidDateRangeIsRejected() {

        var ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.getDemandAndCancellationTrends(
                        TEST_DATE.plusDays(1), TEST_DATE));

        assertTrue(ex.getMessage()
                .contains("INVALID_DATE_RANGE"));
    }

    @Test
    void missingModule4ReturnsDegradedResponse()
            throws Exception {

        FakeModules.inject(service, "bookingService", null);

        var result =
                service.getDemandAndCancellationTrends(
                        null, null);

        assertEquals(
                "booking data unavailable",
                result.get("status"));

        assertEquals("N/A", result.get("peakHour"));

        assertCount(0, result.get("totalOrdersAnalyzed"));
    }
}