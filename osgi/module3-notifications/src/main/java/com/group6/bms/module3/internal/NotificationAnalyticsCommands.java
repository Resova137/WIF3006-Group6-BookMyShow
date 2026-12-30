package com.group6.bms.module3.internal;

import com.group6.bms.api.module3.NotificationAnalyticsService;
import org.osgi.service.component.annotations.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@Component(
        service = NotificationAnalyticsCommands.class,
        property = {
                "osgi.command.scope=m3",
                "osgi.command.function=status",
                "osgi.command.function=help",
                "osgi.command.function=notify",
                "osgi.command.function=waitlist",
                "osgi.command.function=release",
                "osgi.command.function=analytics",
                "osgi.command.function=trends",
                "osgi.command.function=export"
        }
)
public class NotificationAnalyticsCommands {

    @Reference(
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile NotificationAnalyticsService service;

    private NotificationAnalyticsService requireService() {

        NotificationAnalyticsService s = service;

        if (s == null) {
            throw new IllegalStateException(
                    "SERVICE_UNAVAILABLE: Module 3 is unavailable.");
        }

        return s;
    }

    private NotificationAnalyticsService requireStaffService(
            int staffId) {

        NotificationAnalyticsService s = requireService();

        if (!(s instanceof NotificationAnalyticsServiceImpl impl)) {
            throw new SecurityException(
                    "AUTH_CHECK_UNAVAILABLE: Cannot verify staff role.");
        }

        impl.requireStaff(staffId);

        return s;
    }

    private void printError(Exception e) {
        System.out.println("[M3 ERROR] " + e.getMessage());
    }

    private LocalDate parseDate(String value) {

        if (value == null
                || value.isBlank()
                || "ALL".equalsIgnoreCase(value)) {
            return null;
        }

        return LocalDate.parse(value);
    }

    private Integer parseId(String value) {

        if (value == null
                || value.isBlank()
                || "ALL".equalsIgnoreCase(value)) {
            return null;
        }

        int id = Integer.parseInt(value);

        if (id <= 0) {
            throw new IllegalArgumentException(
                    "Filter ID must be positive.");
        }

        return id;
    }

    // Display module status.
    public void status() {

        NotificationAnalyticsService s = service;

        if (s == null) {
            System.out.println(
                    "[M3 DEGRADED] NotificationAnalyticsService unavailable.");
            return;
        }

        System.out.println(
                "[M3 ONLINE] NotificationAnalyticsService BOUND.");

        if (s instanceof NotificationAnalyticsServiceImpl impl) {

            System.out.println("  module2Hall:    "
                    + (impl.isModule2Bound()
                            ? "BOUND" : "UNAVAILABLE"));

            System.out.println("  module4Booking: "
                    + (impl.isModule4Bound()
                            ? "BOUND" : "UNAVAILABLE"));

            System.out.println("  module5Auth:    "
                    + (impl.isModule5Bound()
                            ? "BOUND" : "UNAVAILABLE"));
        }
    }

    // Display available commands.
    public void help() {

        System.out.println("""
                ===== Module 3 Commands =====

                m3:status
                m3:help

                m3:notify <staffId> <userId> <channel> <eventType> <message>

                m3:waitlist <userId> <showId>

                m3:release <staffId> <showId> <releasedSeatCount>

                m3:analytics <staffId>
                m3:analytics <staffId> <fromDate> <toDate> <movieId> <theaterId>

                m3:trends <staffId>
                m3:trends <staffId> <fromDate> <toDate>

                m3:export <staffId> <csv|pdf>
                m3:export <staffId> <csv|pdf> <fromDate> <toDate>

                Dates: YYYY-MM-DD or ALL
                Movie/Theater filters: positive ID or ALL
                =============================
                """);
    }

    // M3.1: Simulated notification dispatcher.
    public void notify(
            int staffId,
            int userId,
            String channel,
            String eventType,
            String message) {

        try {
            NotificationAnalyticsService s =
                    requireStaffService(staffId);

            if (userId <= 0) {
                throw new IllegalArgumentException(
                        "INVALID_USER_ID: User ID must be positive.");
            }

            System.out.println(
                    s.dispatchSimulatedNotification(
                            userId, channel, eventType, message));

        } catch (Exception e) {
            printError(e);
        }
    }

    // M3.2: Join sold-out show waitlist.
    public void waitlist(int userId, int showId) {

        try {
            NotificationAnalyticsService s = requireService();

            System.out.println(
                    s.joinWaitlist(userId, showId));

        } catch (Exception e) {
            printError(e);
        }
    }

    // M3.2: Manual seat-release alert simulation.
    public void release(
            int staffId,
            int showId,
            int releasedSeatCount) {

        try {
            NotificationAnalyticsService s =
                    requireStaffService(staffId);

            if (showId <= 0 || releasedSeatCount <= 0) {
                throw new IllegalArgumentException(
                        "Show ID and released seat count must be positive.");
            }

            System.out.println(
                    s.notifyWaitlistOnSeatRelease(
                            showId, releasedSeatCount));

        } catch (Exception e) {
            printError(e);
        }
    }

    // M3.3: Analytics without filters.
    public void analytics(int staffId) {

        analytics(staffId, "ALL", "ALL", "ALL", "ALL");
    }

    // M3.3: Analytics with filters.
    public void analytics(
            int staffId,
            String fromDate,
            String toDate,
            String movieId,
            String theaterId) {

        try {
            NotificationAnalyticsService s =
                    requireStaffService(staffId);

            var result = s.getBoxOfficeAnalytics(
                    parseDate(fromDate),
                    parseDate(toDate),
                    parseId(movieId),
                    parseId(theaterId));

            System.out.println(
                    "===== BOX-OFFICE ANALYTICS =====");

            result.forEach((key, value) ->
                    System.out.println(key + ": " + value));

        } catch (Exception e) {
            printError(e);
        }
    }

    // M3.4: Trends without date filters.
    public void trends(int staffId) {

        trends(staffId, "ALL", "ALL");
    }

    // M3.4: Trends with date filters.
    public void trends(
            int staffId,
            String fromDate,
            String toDate) {

        try {
            NotificationAnalyticsService s =
                    requireStaffService(staffId);

            var result = s.getDemandAndCancellationTrends(
                    parseDate(fromDate),
                    parseDate(toDate));

            System.out.println(
                    "===== DEMAND AND CANCELLATION TRENDS =====");

            result.forEach((key, value) ->
                    System.out.println(key + ": " + value));

        } catch (Exception e) {
            printError(e);
        }
    }

    // M3.5: Export without date filters.
    public void export(int staffId, String format) {

        export(staffId, format, "ALL", "ALL");
    }

    // M3.5: Export with date filters.
    public void export(
            int staffId,
            String format,
            String fromDate,
            String toDate) {

        try {
            NotificationAnalyticsService s =
                    requireStaffService(staffId);

            String fmt = format.trim()
                    .toLowerCase(Locale.ROOT);

            if (!"csv".equals(fmt) && !"pdf".equals(fmt)) {
                throw new IllegalArgumentException(
                        "UNSUPPORTED_FORMAT: Use CSV or PDF.");
            }

            byte[] bytes = s.exportBoxOfficeReport(
                    fmt,
                    parseDate(fromDate),
                    parseDate(toDate));

            Path directory = Path.of("m3-reports");

            Files.createDirectories(directory);

            String timestamp = LocalDateTime.now().format(
                    DateTimeFormatter.ofPattern(
                            "yyyyMMdd-HHmmss-SSS"));

            Path file = directory.resolve(
                    "box-office-report-"
                            + timestamp + "." + fmt);

            Files.write(
                    file, bytes,
                    java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE);

            System.out.println(
                    "[M3 EXPORT SUCCESS]");

            System.out.println("Format: "
                    + fmt.toUpperCase(Locale.ROOT));

            System.out.println("File: "
                    + file.toAbsolutePath());

            System.out.println("Size: "
                    + bytes.length + " bytes");

        } catch (Exception e) {
            printError(e);
        }
    }
}