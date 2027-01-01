package com.group6.bms.module3.internal;

import com.group6.bms.api.module5.AuthLoyaltyService;
import org.junit.jupiter.api.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class Module3GogoCommandsTest {

    private NotificationAnalyticsServiceImpl service;
    private NotificationAnalyticsCommands commands;

    private ByteArrayOutputStream output;
    private PrintStream originalOut;

    private String jdbcUrl;

    @BeforeEach
    void setUp() throws Exception {

        jdbcUrl = "jdbc:h2:mem:m3_commands_"
                + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";

        service = new NotificationAnalyticsServiceImpl();
        service.initializeDatabase(jdbcUrl);

        commands = new NotificationAnalyticsCommands();

        FakeModules.inject(commands, "service", service);

        AuthLoyaltyService m5 =
                (AuthLoyaltyService) Proxy.newProxyInstance(
                        AuthLoyaltyService.class.getClassLoader(),
                        new Class<?>[]{AuthLoyaltyService.class},
                        (proxy, method, args) -> {

                            if ("hasRole".equals(method.getName())) {

                                int userId = (Integer) args[0];
                                String role = (String) args[1];

                                // Test accounts only:
                                // 1 = CUSTOMER
                                // 4 = ADMIN
                                // 5 = CINEMA_STAFF

                                return switch (userId) {
                                    case 1 -> "CUSTOMER".equals(role);
                                    case 4 -> "ADMIN".equals(role);
                                    case 5 -> "CINEMA_STAFF".equals(role);
                                    default -> false;
                                };
                            }

                            throw new UnsupportedOperationException(
                                    method.getName());
                        });

        FakeModules.inject(
                service, "authLoyaltyService", m5);

        originalOut = System.out;
        output = new ByteArrayOutputStream();

        System.setOut(new PrintStream(
                output, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void tearDown() throws Exception {

        System.setOut(originalOut);

        service.deactivate();

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement()) {

            stmt.execute("SHUTDOWN");
        }
    }

    private String consoleOutput() {

        return output.toString(StandardCharsets.UTF_8);
    }

    private int notificationCount() throws Exception {

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement();
             var rs = stmt.executeQuery(
                     "SELECT COUNT(*) FROM m3_notification_logs")) {

            assertTrue(rs.next());

            return rs.getInt(1);
        }
    }

    @Test
    void cinemaStaffIsAuthorized() {

        assertDoesNotThrow(
                () -> service.requireStaff(5));
    }

    @Test
    void administratorIsAuthorized() {

        assertDoesNotThrow(
                () -> service.requireStaff(4));
    }

    @Test
    void customerCannotPerformStaffActions() {

        var ex = assertThrows(
                SecurityException.class,
                () -> service.requireStaff(1));

        assertTrue(ex.getMessage()
                .contains("ACCESS_DENIED"));
    }

    @Test
    void unknownUserCannotPerformStaffActions() {

        assertThrows(
                SecurityException.class,
                () -> service.requireStaff(999));
    }

    @Test
    void invalidStaffIdIsRejected() {

        var ex = assertThrows(
                SecurityException.class,
                () -> service.requireStaff(0));

        assertTrue(ex.getMessage()
                .contains("STAFF_ID_REQUIRED"));
    }

    @Test
    void missingModule5FailsClosed() throws Exception {

        FakeModules.inject(
                service, "authLoyaltyService", null);

        var ex = assertThrows(
                SecurityException.class,
                () -> service.requireStaff(4));

        assertTrue(ex.getMessage()
                .contains("AUTH_SERVICE_UNAVAILABLE"));
    }

    @Test
    void authorizedStaffCanDispatchNotification()
            throws Exception {

        commands.notify(
                5, 1, "EMAIL",
                "GENERAL", "Staff notification");

        assertTrue(consoleOutput()
                .contains("SIMULATED_SENT"));

        assertEquals(1, notificationCount());
    }

    @Test
    void unauthorizedNotificationCreatesNoDatabaseRecord()
            throws Exception {

        commands.notify(
                1, 5, "EMAIL",
                "GENERAL", "Unauthorized notification");

        assertTrue(consoleOutput()
                .contains("ACCESS_DENIED"));

        assertEquals(0, notificationCount());
    }

    @Test
    void customerCannotAccessAnalytics() {

        commands.analytics(1);

        assertTrue(consoleOutput()
                .contains("ACCESS_DENIED"));

        assertFalse(consoleOutput()
                .contains("BOX-OFFICE ANALYTICS"));
    }

    @Test
    void customerCannotAccessTrends() {

        commands.trends(1);

        assertTrue(consoleOutput()
                .contains("ACCESS_DENIED"));
    }

    @Test
    void customerCannotTriggerSeatReleaseAlerts() {

        commands.release(1, 1, 2);

        assertTrue(consoleOutput()
                .contains("ACCESS_DENIED"));
    }

    @Test
    void customerCannotExportReports() {

        commands.export(1, "pdf");

        assertTrue(consoleOutput()
                .contains("ACCESS_DENIED"));

        assertFalse(consoleOutput()
                .contains("M3 EXPORT SUCCESS"));
    }

    @Test
    void invalidDateInputDisplaysError() {

        commands.analytics(
                4,
                "invalid-date",
                "ALL",
                "ALL",
                "ALL");

        assertTrue(consoleOutput()
                .contains("[M3 ERROR]"));
    }

    @Test
    void invalidFilterIdDisplaysError() {

        commands.analytics(
                4,
                "ALL",
                "ALL",
                "-1",
                "ALL");

        assertTrue(consoleOutput()
                .contains("Filter ID must be positive"));
    }

    @Test
    void unsupportedExportFormatDisplaysError() {

        commands.export(4, "xlsx");

        assertTrue(consoleOutput()
                .contains("UNSUPPORTED_FORMAT"));
    }

    @Test
    void statusDisplaysDependencyAvailability() {

        commands.status();

        String result = consoleOutput();

        assertTrue(result.contains("[M3 ONLINE]"));
        assertTrue(result.contains("module2Hall"));
        assertTrue(result.contains("module4Booking"));
        assertTrue(result.contains("module5Auth"));
        assertTrue(result.contains("BOUND"));
        assertTrue(result.contains("UNAVAILABLE"));
    }

    @Test
    void missingModule3ServiceDisplaysDegradedStatus()
            throws Exception {

        FakeModules.inject(commands, "service", null);

        commands.status();

        assertTrue(consoleOutput()
                .contains("[M3 DEGRADED]"));
    }

    @Test
    void internalNotificationDoesNotRequireStaffRole()
            throws Exception {

        FakeModules.inject(
                service, "authLoyaltyService", null);

        var result = service.dispatchSimulatedNotification(
                1, "EMAIL", "SEAT_RELEASE",
                "Internal module notification");

        assertEquals(
                "SIMULATED_SENT", result.get("status"));

        assertEquals(1, notificationCount());
    }
}
