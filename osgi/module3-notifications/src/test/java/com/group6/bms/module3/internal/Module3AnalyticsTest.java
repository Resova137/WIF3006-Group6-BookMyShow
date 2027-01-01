package com.group6.bms.module3.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module2.HallOperationsService;
import org.junit.jupiter.api.*;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Module3AnalyticsTest {

    private NotificationAnalyticsServiceImpl service;
    private FakeModules.FakeBookingService m4;

    private static final LocalDate TEST_DATE =
            LocalDate.of(2027, 1, 5);

    @BeforeEach
    void setUp() throws Exception {

        service = new NotificationAnalyticsServiceImpl();

        m4 = new FakeModules.FakeBookingService();

        m4.shows = List.of(
                new ShowInfo(
                        1, 1, "Dune", 1, "Hall 1",
                        TEST_DATE.atTime(20, 0),
                        48, List.of()),

                new ShowInfo(
                        2, 2, "Interstellar", 2, "Hall 2",
                        TEST_DATE.atTime(15, 0),
                        48, List.of()));

        m4.bookings = List.of(
                booking("B001", 1, "Dune",
                        "36.00", "CONFIRMED", TEST_DATE),

                booking("B002", 1, "Dune",
                        "28.00", "CONFIRMED", TEST_DATE),

                booking("B003", 1, "Dune",
                        "18.00", "CANCELLED", TEST_DATE),

                booking("B004", 2, "Interstellar",
                        "56.00", "CONFIRMED",
                        TEST_DATE.plusDays(1)));

        FakeModules.inject(service, "bookingService", m4);
    }

    private CheckoutReceipt booking(
            String reference,
            int showId,
            String movieName,
            String amount,
            String status,
            LocalDate date) {

        BigDecimal paid = new BigDecimal(amount);

        return new CheckoutReceipt(
                reference,
                "HOLD-" + reference,
                1,
                showId,
                movieName,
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
                date.atTime(10, 0),
                "CANCELLED".equals(status)
                        ? date.atTime(12, 0)
                        : null);
    }

    private void assertRevenue(
            String expected, Object actual) {

        assertEquals(
                0,
                new BigDecimal(expected).compareTo(
                        new BigDecimal(actual.toString())));
    }

    private void assertCount(long expected, Object actual) {

        assertEquals(
                expected,
                ((Number) actual).longValue());
    }

    @Test
    void analyticsCalculatesCorrectBookingCountsAndRevenue() {

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals("OK", result.get("status"));

        assertCount(4, result.get("totalOrders"));
        assertCount(3, result.get("confirmedBookings"));
        assertCount(1, result.get("cancelledBookings"));

        assertRevenue("120.00", result.get("totalRevenue"));
    }

    @Test
    void revenueIsGroupedByMovieCorrectly() {

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        Map<?, ?> revenue =
                (Map<?, ?>) result.get("revenueByMovie");

        assertRevenue("64.00", revenue.get("Dune"));
        assertRevenue("56.00", revenue.get("Interstellar"));
    }

    @Test
    void revenueIsGroupedByTheaterCorrectly() {

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        Map<?, ?> revenue =
                (Map<?, ?>) result.get("revenueByTheater");

        assertRevenue("64.00", revenue.get("Hall 1"));
        assertRevenue("56.00", revenue.get("Hall 2"));
    }

    @Test
    void bookingDateFilterIsInclusive() {

        var result = service.getBoxOfficeAnalytics(
                TEST_DATE, TEST_DATE, null, null);

        assertCount(3, result.get("totalOrders"));
        assertCount(2, result.get("confirmedBookings"));
        assertCount(1, result.get("cancelledBookings"));

        assertRevenue("64.00", result.get("totalRevenue"));
    }

    @Test
    void movieIdFilterReturnsMatchingBookings() {

        var result = service.getBoxOfficeAnalytics(
                null, null, 2, null);

        assertCount(1, result.get("totalOrders"));

        assertRevenue("56.00", result.get("totalRevenue"));
    }

    @Test
    void theaterIdFilterReturnsMatchingBookings() {

        var result = service.getBoxOfficeAnalytics(
                null, null, null, 1);

        assertCount(3, result.get("totalOrders"));

        assertRevenue("64.00", result.get("totalRevenue"));
    }

    @Test
    void combinedFiltersExcludeNonMatchingBookings() {

        var result = service.getBoxOfficeAnalytics(
                TEST_DATE,
                TEST_DATE.plusDays(1),
                2,
                1);

        assertCount(0, result.get("totalOrders"));

        assertRevenue("0.00", result.get("totalRevenue"));
    }

    @Test
    void invalidDateRangeIsRejected() {

        var ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.getBoxOfficeAnalytics(
                        TEST_DATE.plusDays(1),
                        TEST_DATE,
                        null,
                        null));

        assertTrue(ex.getMessage()
                .contains("INVALID_DATE_RANGE"));
    }

    @Test
    void emptyBookingDataReturnsZeroMetrics() {

        m4.bookings = List.of();

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals("OK", result.get("status"));

        assertCount(0, result.get("totalOrders"));

        assertRevenue("0.00", result.get("totalRevenue"));

        assertEquals(false, result.get("occupancyAvailable"));
    }

    @Test
    void missingModule4ReturnsDegradedResponse()
            throws Exception {

        FakeModules.inject(service, "bookingService", null);

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals(
                "booking data unavailable",
                result.get("status"));

        assertCount(0, result.get("totalOrders"));
    }

    @Test
    void missingModule2DoesNotPreventRevenueCalculation() {

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals("OK", result.get("status"));

        assertRevenue("120.00", result.get("totalRevenue"));

        assertEquals(false, result.get("occupancyAvailable"));

        assertNull(result.get("averageOccupancyRate"));
    }

    @Test
    void occupancyIsRetrievedFromModule2()
            throws Exception {

        List<Integer> requestedShows = new ArrayList<>();

        HallOperationsService m2 =
                (HallOperationsService) Proxy.newProxyInstance(
                        HallOperationsService.class.getClassLoader(),
                        new Class<?>[]{HallOperationsService.class},
                        (proxy, method, args) -> {

                            if (method.getName().equals(
                                    "calculateHallOccupancyRate")) {

                                int showId = (Integer) args[0];

                                requestedShows.add(showId);

                                return showId == 1 ? 50.0 : 100.0;
                            }

                            throw new UnsupportedOperationException(
                                    method.getName());
                        });

        FakeModules.inject(
                service, "hallOperationsService", m2);

        var result = service.getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals(true, result.get("occupancyAvailable"));

        assertEquals(
                75.0,
                ((Number) result.get("averageOccupancyRate"))
                        .doubleValue(),
                0.001);

        assertCount(2, result.get("occupancyShowCount"));

        // Each unique show should be queried only once.
        assertEquals(List.of(1, 2), requestedShows);
    }
}