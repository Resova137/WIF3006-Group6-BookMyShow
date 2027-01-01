package com.group6.bms.osgi.runtime;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module2.HallOperationsService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import org.osgi.framework.*;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;

import javax.sql.DataSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Module 3 OSGi integration tests.
 * Author: Lim Qian Hui (22091617).
 *
 * Verifies real Module 3 service registration, cross-module
 * communication, analytics, waitlist notifications,
 * report export and dynamic bundle lifecycle.
 */
class Module3NotificationAnalyticsIT {

    private static final String MODULE2 = "com.group6.bms.osgi.module2-hall";

    private static final String MODULE3 = "com.group6.bms.osgi.module3-notifications";

    private static final String MODULE4 = "com.group6.bms.osgi.module4-booking";

    private static final String MODULE5 = "com.group6.bms.osgi.module5-auth-loyalty";

    @TempDir
    Path folder;

    private Framework framework;
    private BundleContext ctx;

    // =====================================================
    // Felix setup and teardown
    // =====================================================

    @BeforeEach
    void startFelix() throws Exception {

        Map<String, String> config = new HashMap<>();

        config.put(
                Constants.FRAMEWORK_STORAGE,
                folder.resolve("cache").toString());

        config.put(
                Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                String.join(",",
                        "com.group6.bms.api.dto;version=\"1.0.0\"",
                        "com.group6.bms.api.module1;version=\"1.0.0\"",
                        "com.group6.bms.api.module2;version=\"1.0.0\"",
                        "com.group6.bms.api.module3;version=\"1.0.0\"",
                        "com.group6.bms.api.module4;version=\"1.0.0\"",
                        "com.group6.bms.api.module5;version=\"1.0.0\"",
                        "org.osgi.service.cm;version=\"1.6.1\""));

        config.put(
                Constants.FRAMEWORK_STORAGE_CLEAN,
                Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);

        config.put("gosh.args", "--nointeractive");

        config.put(
                "bms.module5.data.dir",
                folder.resolve("data").toString());

        config.put(
                "bms.module5.jwt.secret",
                "integration-test-signing-key-0123456789");

        config.put(
                "bms.module5.admin.email",
                "admin@m3-it.local");

        config.put(
                "bms.module5.admin.password",
                "Passw0rd1");

        framework = ServiceLoader
                .load(FrameworkFactory.class)
                .findFirst()
                .orElseThrow()
                .newFramework(config);

        framework.start();

        ctx = framework.getBundleContext();

        List<Bundle> installed = new ArrayList<>();

        try (var jars = Files.list(bundleDir())) {

            for (Path jar : jars.sorted().toList()) {

                installed.add(
                        ctx.installBundle(
                                jar.toUri().toString()));
            }
        }

        for (Bundle bundle : installed) {
            bundle.start();
        }

        awaitService(NotificationAnalyticsService.class);
        awaitService(BookingLifecycleService.class);
        awaitService(HallOperationsService.class);
        awaitService(AuthLoyaltyService.class);
    }

    @AfterEach
    void stopFelix() throws Exception {

        if (framework != null) {

            framework.stop();

            framework.waitForStop(10_000);
        }
    }

    // =====================================================
    // Helper methods
    // =====================================================

    private static Path bundleDir() {

        return Path.of(
                System.getProperty(
                        "felix.bundle.dir",
                        "target/felix-dist/bundle"))
                .toAbsolutePath();
    }

    private Bundle bundle(String symbolicName) {

        return Arrays.stream(ctx.getBundles())
                .filter(b -> symbolicName.equals(
                        b.getSymbolicName()))
                .findFirst()
                .orElseThrow();
    }

    private <T> T awaitService(Class<T> type)
            throws Exception {

        long deadline = System.currentTimeMillis() + 10_000;

        while (System.currentTimeMillis() < deadline) {

            ServiceReference<?>[] refs = ctx.getAllServiceReferences(
                    type.getName(), null);

            if (refs != null) {

                for (ServiceReference<?> ref : refs) {

                    Object service = ctx.getService(ref);

                    if (type.isInstance(service)) {
                        return type.cast(service);
                    }

                    if (service != null) {
                        ctx.ungetService(ref);
                    }
                }
            }

            Thread.sleep(50);
        }

        throw new AssertionError(
                "Timed out waiting for service: "
                        + type.getName());
    }

    private NotificationAnalyticsService m3()
            throws Exception {

        return awaitService(
                NotificationAnalyticsService.class);
    }

    private BookingLifecycleService m4()
            throws Exception {

        return awaitService(
                BookingLifecycleService.class);
    }

    private CheckoutReceipt bookSeats(
            int userId,
            int showId,
            List<String> seats) throws Exception {

        BookingLifecycleService booking = m4();

        SeatHoldDto hold = booking.createSeatHold(
                userId, showId, seats, 120L);

        return booking.checkout(
                hold.holdToken(),
                "CARD",
                "VISA-4242",
                null,
                Map.of(),
                0);
    }

    private DataSource database() throws Exception {

        Class<?> type = bundle("com.h2database")
                .loadClass("org.h2.jdbcx.JdbcDataSource");

        Object ds = type.getDeclaredConstructor()
                .newInstance();

        type.getMethod("setURL", String.class)
                .invoke(ds,
                        "jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1");

        type.getMethod("setUser", String.class)
                .invoke(ds, "sa");

        type.getMethod("setPassword", String.class)
                .invoke(ds, "");

        return (DataSource) ds;
    }

    private int countRows(String sql) throws Exception {

        try (var conn = database().getConnection();
                var stmt = conn.createStatement();
                var rs = stmt.executeQuery(sql)) {

            assertTrue(rs.next());

            return rs.getInt(1);
        }
    }

    private void assertCount(long expected, Object actual) {

        assertEquals(
                expected,
                ((Number) actual).longValue());
    }

    private void assertRevenue(
            BigDecimal expected, Object actual) {

        assertEquals(
                0,
                expected.compareTo(
                        new BigDecimal(actual.toString())));
    }

    // =====================================================
    // IT-M3-01: Bundle encapsulation and service registration
    // =====================================================

    @Test
    void module3BundleIsActiveAndStrictlyEncapsulated()
            throws Exception {

        Bundle m3Bundle = bundle(MODULE3);

        assertEquals(
                Bundle.ACTIVE, m3Bundle.getState());

        assertNotNull(m3());

        try (var jars = Files.list(bundleDir());
                JarFile jar = new JarFile(
                        jars.filter(p -> p.getFileName()
                                .toString()
                                .startsWith("module3-"))
                                .findFirst()
                                .orElseThrow()
                                .toFile())) {

            String exports = jar.getManifest()
                    .getMainAttributes()
                    .getValue("Export-Package");

            assertTrue(
                    exports == null || exports.isBlank());

            String imports = jar.getManifest()
                    .getMainAttributes()
                    .getValue("Import-Package");

            assertFalse(imports.contains("org.springframework"));

            assertFalse(
                    imports.contains("com.group6.bms.module"));

            var dsEntry = jar.getJarEntry(
                    "OSGI-INF/com.group6.bms.module3.internal."
                            + "NotificationAnalyticsServiceImpl.xml");

            assertNotNull(dsEntry);

            String xml = new String(
                    jar.getInputStream(dsEntry).readAllBytes(),
                    StandardCharsets.UTF_8);

            List<String> references = xml.lines()
                    .filter(line -> line.contains("<reference"))
                    .toList();

            assertEquals(3, references.size());

            for (String iface : List.of(
                    "HallOperationsService",
                    "BookingLifecycleService",
                    "AuthLoyaltyService")) {

                String reference = references.stream()
                        .filter(line -> line.contains(iface))
                        .findFirst()
                        .orElseThrow();

                assertTrue(reference.contains("0..1"));
                assertTrue(reference.contains("dynamic"));
                assertTrue(reference.contains("greedy"));
            }
        }

        assertThrows(
                ClassNotFoundException.class,
                () -> bundle(MODULE4).loadClass(
                        "com.group6.bms.module3.internal."
                                + "NotificationAnalyticsServiceImpl"));

        ServiceReference<NotificationAnalyticsService> ref = ctx.getServiceReference(
                NotificationAnalyticsService.class);

        assertNotNull(ref);

        assertEquals(m3Bundle, ref.getBundle());
    }

    // =====================================================
    // IT-M3-02: Real notification dispatcher
    // =====================================================

    @Test
    void simulatedNotificationIsPersistedInsideFelix()
            throws Exception {

        var result = m3().dispatchSimulatedNotification(
                1,
                "EMAIL",
                "NOW_SHOWING",
                "Dune is now showing!");

        assertEquals(
                "SIMULATED_SENT", result.get("status"));

        assertEquals("EMAIL", result.get("channel"));

        assertNotNull(result.get("notificationId"));

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_notification_logs
                        WHERE event_type = 'NOW_SHOWING'
                        """));
    }

    // =====================================================
    // IT-M3-03: M4 cancellation triggers M3 waitlist alert
    // =====================================================

    @Test
    void cancellationAutomaticallyNotifiesWaitingCustomer()
            throws Exception {

        BookingLifecycleService booking = m4();

        ShowInfo show = booking.listShows().stream()
                .filter(s -> s.showId() == 1)
                .findFirst()
                .orElseThrow();

        List<String> availableSeats = show.seats().stream()
                .filter(SeatInfo::available)
                .map(SeatInfo::seatNo)
                .toList();

        assertFalse(availableSeats.isEmpty());

        // Fill every remaining available seat.
        CheckoutReceipt receipt = bookSeats(1, 1, availableSeats);

        assertEquals("CONFIRMED", receipt.status());

        var waiting = m3().joinWaitlist(2, 1);

        assertEquals("WAITING", waiting.get("status"));

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_waitlist_entries
                        WHERE user_id = 2
                        AND show_id = 1
                        AND status = 'WAITING'
                        """));

        // Real Module 4 cancellation.
        // Do NOT manually call M3 notifyWaitlistOnSeatRelease.
        CancelReceipt cancelled = booking.cancelBooking(
                receipt.bookingReference(),
                "Customer cancellation");

        assertEquals("CANCELLED", cancelled.status());

        assertFalse(cancelled.cinemaInitiated());

        // Allow the post-commit notification hook to finish.
        long deadline = System.currentTimeMillis() + 5000;

        while (countRows("""
                SELECT COUNT(*)
                FROM m3_waitlist_entries
                WHERE user_id = 2
                AND show_id = 1
                AND status = 'NOTIFIED'
                """) == 0
                && System.currentTimeMillis() < deadline) {

            Thread.sleep(50);
        }

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_waitlist_entries
                        WHERE user_id = 2
                        AND show_id = 1
                        AND status = 'NOTIFIED'
                        """));

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_notification_logs
                        WHERE user_id = 2
                        AND event_type = 'SEAT_RELEASE'
                        AND status = 'SIMULATED_SENT'
                        """));
    }

    // =====================================================
    // IT-M3-04: Analytics using real Module 4 data
    // =====================================================

    @Test
    void analyticsReadsRealBookingDataAndFilters()
            throws Exception {

        CheckoutReceipt receipt = bookSeats(1, 1, List.of("1A"));

        ShowInfo show = m4().listShows().stream()
                .filter(s -> s.showId() == 1)
                .findFirst()
                .orElseThrow();

        var analytics = m3().getBoxOfficeAnalytics(
                receipt.createdAt().toLocalDate(),
                receipt.createdAt().toLocalDate(),
                show.movieId(),
                show.theaterId());

        assertEquals("OK", analytics.get("status"));

        assertCount(1, analytics.get("totalOrders"));

        assertCount(1, analytics.get("confirmedBookings"));

        assertRevenue(
                receipt.totalPaid(),
                analytics.get("totalRevenue"));

        var excluded = m3().getBoxOfficeAnalytics(
                null, null, 999999, null);

        assertCount(0, excluded.get("totalOrders"));

        m4().cancelBooking(
                receipt.bookingReference(),
                "Analytics cancellation test");

        var after = m3().getBoxOfficeAnalytics(
                null, null, null, null);

        assertCount(1, after.get("cancelledBookings"));

        assertRevenue(
                BigDecimal.ZERO,
                after.get("totalRevenue"));
    }

    // =====================================================
    // IT-M3-05: Real Module 2 occupancy
    // =====================================================

    @Test
    void analyticsReusesRealModule2Occupancy()
            throws Exception {

        bookSeats(1, 1, List.of("1A"));

        HallOperationsService m2 = awaitService(HallOperationsService.class);

        double expected = m2.calculateHallOccupancyRate(1);

        var analytics = m3().getBoxOfficeAnalytics(
                null, null, null, null);

        assertEquals(
                true, analytics.get("occupancyAvailable"));

        assertCount(
                1, analytics.get("occupancyShowCount"));

        assertEquals(
                Math.round(expected * 100.0) / 100.0,
                ((Number) analytics.get(
                        "averageOccupancyRate")).doubleValue(),
                0.001);
    }

    // =====================================================
    // IT-M3-06: Updated show time and demand trends
    // =====================================================

    @Test
    void demandTrendsUseUpdatedModule4ShowTime()
            throws Exception {

        bookSeats(1, 1, List.of("1A"));

        LocalDateTime firstTime = LocalDateTime.now()
                .plusDays(3)
                .withHour(15)
                .withMinute(0)
                .withSecond(0)
                .withNano(0);

        assertTrue(
                m4().updateShowDateTime(1, firstTime));

        var before = m3().getDemandAndCancellationTrends(
                null, null);

        assertEquals("15:00", before.get("peakHour"));

        LocalDateTime updatedTime = firstTime.withHour(22);

        assertTrue(
                m4().updateShowDateTime(1, updatedTime));

        var after = m3().getDemandAndCancellationTrends(
                null, null);

        assertEquals("22:00", after.get("peakHour"));

        Map<?, ?> demand = (Map<?, ?>) after.get("demandByHour");

        assertFalse(demand.containsKey("15:00"));

        assertCount(1, demand.get("22:00"));
    }

    // =====================================================
    // IT-M3-07: Real Module 5 role verification
    // =====================================================

    @Test
    void module3UsesRealModule5RoleVerification()
            throws Exception {

        AuthLoyaltyService auth = awaitService(AuthLoyaltyService.class);

        // The existing Module 5 integration tests
        // use 900001 as the bootstrap administrator.
        int adminId = 900001;

        assertTrue(auth.hasRole(adminId, "ADMIN"));

        Object service = m3();

        var requireStaff = service.getClass()
                .getMethod("requireStaff", int.class);

        assertDoesNotThrow(
                () -> requireStaff.invoke(service, adminId));

        var denied = assertThrows(
                java.lang.reflect.InvocationTargetException.class,
                () -> requireStaff.invoke(service, 999999));

        assertInstanceOf(
                SecurityException.class,
                denied.getCause());

        assertTrue(denied.getCause()
                .getMessage().contains("ACCESS_DENIED"));

        // Module 5 unavailable: staff actions must fail closed.
        Bundle m5Bundle = bundle(MODULE5);

        m5Bundle.stop();

        try {

            var unavailable = assertThrows(
                    java.lang.reflect.InvocationTargetException.class,
                    () -> requireStaff.invoke(service, adminId));

            assertTrue(unavailable.getCause()
                    .getMessage()
                    .contains("AUTH_SERVICE_UNAVAILABLE"));

        } finally {

            m5Bundle.start();

            awaitService(AuthLoyaltyService.class);
        }
    }

    // =====================================================
    // IT-M3-08: Real CSV and PDF export
    // =====================================================

    @Test
    void exportsReportsUsingRealBookingData()
            throws Exception {

        CheckoutReceipt receipt = bookSeats(1, 1, List.of("1A"));

        byte[] csv = m3().exportBoxOfficeReport(
                "csv", null, null);

        byte[] pdf = m3().exportBoxOfficeReport(
                "pdf", null, null);

        String csvText = new String(csv, StandardCharsets.UTF_8);

        String pdfText = new String(pdf, StandardCharsets.US_ASCII);

        assertTrue(csvText.startsWith("FromDate,ToDate"));

        String paid = receipt.totalPaid()
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .toPlainString();

        assertTrue(csvText.contains(paid));

        assertTrue(pdfText.startsWith("%PDF-1.4"));

        assertTrue(pdfText.contains("Total Orders: 1"));

        assertTrue(pdfText.contains(
                "Total Revenue: RM " + paid));

        assertTrue(pdfText.stripTrailing()
                .endsWith("%%EOF"));

        Path csvFile = folder.resolve("report.csv");
        Path pdfFile = folder.resolve("report.pdf");

        Files.write(csvFile, csv);
        Files.write(pdfFile, pdf);

        assertTrue(Files.size(csvFile) > 0);
        assertTrue(Files.size(pdfFile) > 0);
    }

    // =====================================================
    // IT-M3-09: Hot-unplug, restart and persistence
    // =====================================================

    @Test
    void module3HotRestartPreservesNotificationData()
            throws Exception {

        m3().dispatchSimulatedNotification(
                1, "EMAIL", "GENERAL", "Before restart");

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_notification_logs
                        """));

        Bundle m3Bundle = bundle(MODULE3);

        m3Bundle.stop();

        assertNull(ctx.getServiceReference(
                NotificationAnalyticsService.class));

        // Module 4 remains available without Module 3.
        assertFalse(m4().listShows().isEmpty());

        m3Bundle.start();

        NotificationAnalyticsService restored = m3();

        assertNotNull(restored);

        assertEquals(Bundle.ACTIVE, m3Bundle.getState());

        assertEquals(
                1,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_notification_logs
                        """));

        restored.dispatchSimulatedNotification(
                2, "IN_APP", "GENERAL", "After restart");

        assertEquals(
                2,
                countRows("""
                        SELECT COUNT(*)
                        FROM m3_notification_logs
                        """));
    }

    // =====================================================
    // IT-M3-10: Missing Module 4 graceful degradation
    // =====================================================

    @Test
    void module3HandlesMissingModule4Gracefully()
            throws Exception {

        Bundle m4Bundle = bundle(MODULE4);

        m4Bundle.stop();

        try {

            var analytics = m3().getBoxOfficeAnalytics(
                    null, null, null, null);

            assertEquals(
                    "booking data unavailable",
                    analytics.get("status"));

            var trends = m3().getDemandAndCancellationTrends(
                    null, null);

            assertEquals(
                    "booking data unavailable",
                    trends.get("status"));

            var rejected = assertThrows(
                    IllegalStateException.class,
                    () -> m3().joinWaitlist(1, 1));

            assertTrue(rejected.getMessage()
                    .contains("BOOKING_DATA_UNAVAILABLE"));

            // Notifications do not depend on Module 4.
            var notification = m3().dispatchSimulatedNotification(
                    1, "EMAIL", "GENERAL",
                    "Module 4 unavailable");

            assertEquals(
                    "SIMULATED_SENT",
                    notification.get("status"));

        } finally {

            m4Bundle.start();

            awaitService(BookingLifecycleService.class);
        }
    }
}
