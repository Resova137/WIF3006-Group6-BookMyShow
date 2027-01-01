package com.group6.bms.module3.internal;

import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import com.group6.bms.api.module2.HallOperationsService;
import com.group6.bms.api.dto.BookingModels.ShowInfo;
import com.group6.bms.api.dto.BookingModels.SeatInfo;
import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.concurrent.locks.ReentrantLock;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.service.component.annotations.*;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Component(service = NotificationAnalyticsService.class, immediate = true)
public class NotificationAnalyticsServiceImpl implements NotificationAnalyticsService {

    private static final String JDBC_URL = "jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1";
    private JdbcDataSource dataSource;
    private final ReentrantLock waitlistLock = new ReentrantLock(true);

    private void validateDateRange(
            LocalDate fromDate, LocalDate toDate) {

        if (fromDate != null
                && toDate != null
                && fromDate.isAfter(toDate)) {

            throw new IllegalArgumentException(
                    "INVALID_DATE_RANGE: fromDate must not be after toDate.");
        }
    }

    private boolean matchesDateRange(
            LocalDateTime createdAt,
            LocalDate fromDate,
            LocalDate toDate) {

        if (createdAt == null) {
            return fromDate == null && toDate == null;
        }

        LocalDate date = createdAt.toLocalDate();

        if (fromDate != null && date.isBefore(fromDate)) {
            return false;
        }

        if (toDate != null && date.isAfter(toDate)) {
            return false;
        }

        return true;
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC, policyOption = ReferencePolicyOption.GREEDY)
    private volatile BookingLifecycleService bookingService;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC, policyOption = ReferencePolicyOption.GREEDY)
    private volatile AuthLoyaltyService authLoyaltyService;

    @Reference(
        cardinality = ReferenceCardinality.OPTIONAL,
        policy = ReferencePolicy.DYNAMIC,
        policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile HallOperationsService hallOperationsService;

    public boolean isModule2Bound() {
        return hallOperationsService != null;
    }

    @Activate
    public void activate() {
        initializeDatabase(JDBC_URL);
    }

    // Package-private initialization for isolated unit tests.
    void initializeDatabase(String jdbcUrl) {
        dataSource = new JdbcDataSource();
        dataSource.setURL(jdbcUrl);
        dataSource.setUser("sa");
        dataSource.setPassword("");
        initSchema();
    }

    @Deactivate
    public void deactivate() {
        // H2 in-memory DB persists across bundle restarts via DB_CLOSE_DELAY=-1
    }

    private void initSchema() {
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                        CREATE TABLE IF NOT EXISTS m3_notification_logs (
                            id INT AUTO_INCREMENT PRIMARY KEY,
                            user_id INT NOT NULL,
                            channel VARCHAR(32) NOT NULL,
                            event_type VARCHAR(64) NOT NULL,
                            message VARCHAR(1000) NOT NULL,
                            status VARCHAR(32) NOT NULL,
                            sent_at TIMESTAMP NOT NULL
                        )
                    """);
            stmt.execute("""
                        CREATE TABLE IF NOT EXISTS m3_waitlist_entries (
                            id INT AUTO_INCREMENT PRIMARY KEY,
                            user_id INT NOT NULL,
                            show_id INT NOT NULL,
                            status VARCHAR(32) NOT NULL,
                            joined_at TIMESTAMP NOT NULL,
                            notified_at TIMESTAMP
                        )
                    """);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize Module 3 H2 schema", e);
        }
    }

    public boolean isModule4Bound() {
        return bookingService != null;
    }

    public boolean isModule5Bound() {
        return authLoyaltyService != null;
    }

    public void requireStaff(int userId) {

        AuthLoyaltyService m5 = authLoyaltyService;

        if (m5 == null) {
            throw new SecurityException(
                    "AUTH_SERVICE_UNAVAILABLE: Module 5 is unavailable.");
        }

        if (userId <= 0) {
            throw new SecurityException(
                    "STAFF_ID_REQUIRED: A valid staff user ID is required.");
        }

        if (!m5.hasRole(userId, "CINEMA_STAFF")
                && !m5.hasRole(userId, "ADMIN")) {

            throw new SecurityException(
                    "ACCESS_DENIED: User " + userId
                            + " is not cinema staff or an administrator.");
        }
    }

    @Override
    public Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType,
            String message) {
        String ch = (channel == null || channel.isBlank()) ? "IN_APP" : channel.trim().toUpperCase(Locale.ROOT);
        String ev = (eventType == null || eventType.isBlank()) ? "GENERAL" : eventType.trim().toUpperCase(Locale.ROOT);
        String prefix = "[SIMULATED / SANDBOX] ";
        String safeMsg = (message == null) ? "" : message;
        int maxLen = 1000 - prefix.length();

        if (safeMsg.length() > maxLen) {
            safeMsg = safeMsg.substring(0, maxLen);

            // Avoid cutting a Unicode surrogate pair in half.
            if (!safeMsg.isEmpty()
                    && Character.isHighSurrogate(
                            safeMsg.charAt(safeMsg.length() - 1))) {
                safeMsg = safeMsg.substring(0, safeMsg.length() - 1);
            }
        }
        String fullMsg = prefix + safeMsg;
        LocalDateTime now = LocalDateTime.now();

        Map<String, Object> result = new LinkedHashMap<>();
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO m3_notification_logs (user_id, channel, event_type, message, status, sent_at) VALUES (?, ?, ?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, userId);
            ps.setString(2, ch);
            ps.setString(3, ev);
            ps.setString(4, fullMsg);
            ps.setString(5, "SIMULATED_SENT");
            ps.setTimestamp(6, Timestamp.valueOf(now));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next())
                    result.put("notificationId", keys.getInt(1));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to log notification", e);
        }

        result.put("userId", userId);
        result.put("channel", ch);
        result.put("eventType", ev);
        result.put("message", fullMsg);
        result.put("status", "SIMULATED_SENT");
        result.put("createdAt", now.toString());
        return result;
    }

    @Override
    public Map<String, Object> joinWaitlist(int userId, int showId) {

        if (userId <= 0 || showId <= 0) {
            throw new IllegalArgumentException(
                    "INVALID_REQUEST: userId and showId must be positive.");
        }

        BookingLifecycleService m4 = bookingService;

        if (m4 == null) {
            throw new IllegalStateException(
                    "BOOKING_DATA_UNAVAILABLE: Module 4 is unavailable.");
        }

        waitlistLock.lock();

        try {
            ShowInfo show = m4.listShows().stream()
                    .filter(s -> s.showId() == showId)
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "SHOW_NOT_FOUND: Show " + showId + " not found."));

            List<SeatInfo> seats = show.seats();

            if (seats == null || seats.isEmpty()) {
                throw new IllegalStateException(
                        "NO_CONFIGURED_SEATS: Show has no configured seats.");
            }

            boolean hasAvailableSeats = seats.stream()
                    .anyMatch(SeatInfo::available);

            if (hasAvailableSeats) {
                throw new IllegalStateException(
                        "SEATS_AVAILABLE: Cannot join waitlist because seats are still available.");
            }

            Map<String, Object> result = new LinkedHashMap<>();

            try (Connection conn = dataSource.getConnection()) {

                try (PreparedStatement check = conn.prepareStatement(
                        """
                        SELECT id, joined_at
                        FROM m3_waitlist_entries
                        WHERE user_id = ?
                        AND show_id = ?
                        AND status = 'WAITING'
                        """)) {

                    check.setInt(1, userId);
                    check.setInt(2, showId);

                    try (ResultSet rs = check.executeQuery()) {
                        if (rs.next()) {
                            result.put("waitlistId", rs.getInt("id"));
                            result.put("userId", userId);
                            result.put("showId", showId);
                            result.put("status", "WAITING");
                            result.put("alreadyEnrolled", true);
                            result.put("joinedAt",
                                    rs.getTimestamp("joined_at")
                                            .toLocalDateTime().toString());

                            return result;
                        }
                    }
                }

                LocalDateTime now = LocalDateTime.now();

                try (PreparedStatement insert = conn.prepareStatement(
                        """
                        INSERT INTO m3_waitlist_entries
                        (user_id, show_id, status, joined_at)
                        VALUES (?, ?, 'WAITING', ?)
                        """,
                        Statement.RETURN_GENERATED_KEYS)) {

                    insert.setInt(1, userId);
                    insert.setInt(2, showId);
                    insert.setTimestamp(3, Timestamp.valueOf(now));
                    insert.executeUpdate();

                    try (ResultSet keys = insert.getGeneratedKeys()) {
                        if (keys.next()) {
                            result.put("waitlistId", keys.getInt(1));
                        }
                    }
                }

                result.put("userId", userId);
                result.put("showId", showId);
                result.put("status", "WAITING");
                result.put("alreadyEnrolled", false);
                result.put("joinedAt", now.toString());

                return result;

            } catch (SQLException e) {
                throw new IllegalStateException(
                        "Failed to join waitlist", e);
            }

        } finally {
            waitlistLock.unlock();
        }
    }

    @Override
    public List<Map<String, Object>> notifyWaitlistOnSeatRelease(
            int showId, int releasedSeatCount) {

        if (releasedSeatCount <= 0) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> alerts = new ArrayList<>();

        waitlistLock.lock();

        try (Connection conn = dataSource.getConnection()) {

            conn.setAutoCommit(false);

            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT id, user_id
                        FROM m3_waitlist_entries
                        WHERE show_id = ?
                        AND status = 'WAITING'
                        ORDER BY joined_at ASC, id ASC
                        LIMIT ?
                        FOR UPDATE
                        """)) {

                    ps.setInt(1, showId);
                    ps.setInt(2, releasedSeatCount);

                    try (ResultSet rs = ps.executeQuery()) {

                        while (rs.next()) {

                            int waitlistId = rs.getInt("id");
                            int userId = rs.getInt("user_id");
                            LocalDateTime now = LocalDateTime.now();

                            try (PreparedStatement upd =
                                    conn.prepareStatement(
                                            """
                                            UPDATE m3_waitlist_entries
                                            SET status = 'NOTIFIED',
                                                notified_at = ?
                                            WHERE id = ?
                                            AND status = 'WAITING'
                                            """)) {

                                upd.setTimestamp(1, Timestamp.valueOf(now));
                                upd.setInt(2, waitlistId);

                                if (upd.executeUpdate() != 1) {
                                    continue;
                                }
                            }

                            String message =
                                    "[SIMULATED / SANDBOX] "
                                    + "Seats released for show ID "
                                    + showId + " ("
                                    + releasedSeatCount
                                    + " available). Book now!";

                            Map<String, Object> notification =
                                    new LinkedHashMap<>();

                            try (PreparedStatement insert =
                                    conn.prepareStatement(
                                            """
                                            INSERT INTO m3_notification_logs
                                            (user_id, channel, event_type,
                                            message, status, sent_at)
                                            VALUES (?, ?, ?, ?, ?, ?)
                                            """,
                                            Statement.RETURN_GENERATED_KEYS)) {

                                insert.setInt(1, userId);
                                insert.setString(2, "EMAIL");
                                insert.setString(3, "SEAT_RELEASE");
                                insert.setString(4, message);
                                insert.setString(5, "SIMULATED_SENT");
                                insert.setTimestamp(6, Timestamp.valueOf(now));

                                insert.executeUpdate();

                                try (ResultSet keys =
                                        insert.getGeneratedKeys()) {

                                    if (keys.next()) {
                                        notification.put(
                                                "notificationId",
                                                keys.getInt(1));
                                    }
                                }
                            }

                            notification.put("userId", userId);
                            notification.put("channel", "EMAIL");
                            notification.put("eventType", "SEAT_RELEASE");
                            notification.put("message", message);
                            notification.put("status", "SIMULATED_SENT");
                            notification.put("createdAt", now.toString());
                            notification.put("waitlistId", waitlistId);
                            notification.put("showId", showId);

                            alerts.add(notification);
                        }
                    }
                }

                conn.commit();
                return alerts;

            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to notify waitlist", e);

        } finally {
            waitlistLock.unlock();
        }
    }

    @Override
    public Map<String, Object> getBoxOfficeAnalytics(
            LocalDate fromDate,
            LocalDate toDate,
            Integer movieId,
            Integer theaterId) {

        validateDateRange(fromDate, toDate);

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("fromDate", fromDate != null ? fromDate.toString() : "ALL");
        response.put("toDate", toDate != null ? toDate.toString() : "ALL");
        response.put("movieIdFilter", movieId);
        response.put("theaterIdFilter", theaterId);

        // Capture the dynamic OSGi service reference once.
        BookingLifecycleService m4 = bookingService;

        if (m4 == null) {
            response.put("status", "booking data unavailable");
            response.put("totalOrders", 0);
            response.put("confirmedBookings", 0);
            response.put("cancelledBookings", 0);
            response.put("totalRevenue", 0.0);
            response.put("revenueByMovie", Map.of());
            response.put("revenueByTheater", Map.of());
            response.put("occupancyAvailable", false);
            response.put("averageOccupancyRate", null);
            response.put("occupancyShowCount", 0);
            return response;
        }

        List<CheckoutReceipt> bookings = m4.listBookings();

        // Match booking records with current show information.
        Map<Integer, ShowInfo> showsById = new HashMap<>();

        for (ShowInfo show : m4.listShows()) {
            showsById.put(show.showId(), show);
        }

        BigDecimal totalRevenue = BigDecimal.ZERO;

        long confirmedCount = 0;
        long cancelledCount = 0;

        Map<String, BigDecimal> revenueByMovie = new LinkedHashMap<>();
        Map<String, BigDecimal> revenueByTheater = new LinkedHashMap<>();

        Set<Integer> confirmedShowIds = new LinkedHashSet<>();

        for (CheckoutReceipt booking : bookings) {

            // Apply booking creation-date filters.
            if (!matchesDateRange(
                    booking.createdAt(), fromDate, toDate)) {
                continue;
            }

            ShowInfo show = showsById.get(booking.showId());

            // Apply movie filter.
            if (movieId != null
                    && (show == null || show.movieId() != movieId)) {
                continue;
            }

            // Apply theater filter.
            if (theaterId != null
                    && (show == null || show.theaterId() != theaterId)) {
                continue;
            }

            String status = booking.status() == null
                    ? ""
                    : booking.status().toUpperCase(Locale.ROOT);

            if ("CANCELLED".equals(status)) {
                cancelledCount++;
                continue;
            }

            if (!"CONFIRMED".equals(status)) {
                continue;
            }

            confirmedCount++;

            BigDecimal paid = booking.totalPaid() == null
                    ? BigDecimal.ZERO
                    : booking.totalPaid();

            totalRevenue = totalRevenue.add(paid);

            if (booking.showId() > 0) {
                confirmedShowIds.add(booking.showId());
            }

            String movieName = booking.movieName() == null
                    ? "Unknown"
                    : booking.movieName();

            String theaterName = show == null
                    || show.theaterName() == null
                    ? "Unknown"
                    : show.theaterName();

            revenueByMovie.merge(
                    movieName, paid, BigDecimal::add);

            revenueByTheater.merge(
                    theaterName, paid, BigDecimal::add);
        }

        // Reuse Module 2 occupancy calculations.
        HallOperationsService m2 = hallOperationsService;

        List<Double> occupancyRates = new ArrayList<>();

        if (m2 != null) {
            for (Integer showId : confirmedShowIds) {
                try {
                    double rate = m2.calculateHallOccupancyRate(showId);

                    if (Double.isFinite(rate)
                            && rate >= 0.0
                            && rate <= 100.0) {

                        occupancyRates.add(rate);
                    }

                } catch (RuntimeException e) {
                    System.err.println(
                            "[OSGi Module 3] Occupancy unavailable for show "
                                    + showId + ": " + e.getMessage());
                }
            }
        }

        boolean occupancyAvailable = !occupancyRates.isEmpty();

        Double averageOccupancy = occupancyAvailable
                ? occupancyRates.stream()
                        .mapToDouble(Double::doubleValue)
                        .average()
                        .orElse(0.0)
                : null;

        if (averageOccupancy != null) {
            averageOccupancy =
                    Math.round(averageOccupancy * 100.0) / 100.0;
        }

        response.put("status", "OK");
        response.put("totalOrders", confirmedCount + cancelledCount);
        response.put("confirmedBookings", confirmedCount);
        response.put("cancelledBookings", cancelledCount);

        response.put("totalRevenue",
                totalRevenue.setScale(2, RoundingMode.HALF_UP));

        response.put("revenueByMovie", revenueByMovie);
        response.put("revenueByTheater", revenueByTheater);

        response.put("occupancyAvailable", occupancyAvailable);
        response.put("averageOccupancyRate", averageOccupancy);
        response.put("occupancyShowCount", occupancyRates.size());

        response.put("occupancyNote",
                "Average current occupancy of unique shows "
                        + "with matching confirmed bookings. "
                        + "Cancelled-only shows are excluded.");

        response.put("note",
                "Computed using Module 4 shared OSGi booking "
                        + "and show services.");

        return response;
    }

    @Override
    public Map<String, Object> getDemandAndCancellationTrends(
            LocalDate fromDate, LocalDate toDate) {

        validateDateRange(fromDate, toDate);

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("fromDate",
                fromDate != null ? fromDate.toString() : "ALL");
        response.put("toDate",
                toDate != null ? toDate.toString() : "ALL");

        BookingLifecycleService m4 = bookingService;

        if (m4 == null) {
            response.put("status", "booking data unavailable");
            response.put("totalOrdersAnalyzed", 0);
            response.put("cancelledOrders", 0);
            response.put("peakHour", "N/A");
            response.put("cancellationRatePercent", 0.0);
            response.put("demandByHour", Map.of());
            response.put("cancellationsByDate", Map.of());
            return response;
        }

        List<CheckoutReceipt> bookings = m4.listBookings();

        // Read current show information instead of old booking snapshots.
        Map<Integer, ShowInfo> showsById = new HashMap<>();

        for (ShowInfo show : m4.listShows()) {
            showsById.put(show.showId(), show);
        }

        Map<String, Long> demandByHour = new TreeMap<>();
        Map<String, Long> cancellationsByDate = new TreeMap<>();

        long totalOrders = 0;
        long cancelledOrders = 0;
        long missingShowTime = 0;
        long missingCancellationTime = 0;

        for (CheckoutReceipt booking : bookings) {

            // Filter using booking creation date.
            if (!matchesDateRange(
                    booking.createdAt(), fromDate, toDate)) {
                continue;
            }

            String status = booking.status() == null
                    ? ""
                    : booking.status().toUpperCase(Locale.ROOT);

            if (!"CONFIRMED".equals(status)
                    && !"CANCELLED".equals(status)) {
                continue;
            }

            totalOrders++;

            if ("CANCELLED".equals(status)) {

                cancelledOrders++;

                if (booking.cancelledAt() != null) {

                    String cancellationDate =
                            booking.cancelledAt()
                                    .toLocalDate().toString();

                    cancellationsByDate.merge(
                            cancellationDate, 1L, Long::sum);

                } else {
                    missingCancellationTime++;
                }
            }

            // Resolve the latest show time through Module 4.
            ShowInfo show = showsById.get(booking.showId());

            if (show == null || show.showDateTime() == null) {
                missingShowTime++;
                continue;
            }

            String hourBucket = String.format(
                    Locale.ROOT,
                    "%02d:00",
                    show.showDateTime().getHour());

            demandByHour.merge(hourBucket, 1L, Long::sum);
        }

        // Highest demand first; earliest hour wins if tied.
        String peakHour = demandByHour.entrySet().stream()
                .sorted(
                        Comparator
                                .<Map.Entry<String, Long>>comparingLong(
                                        Map.Entry::getValue)
                                .reversed()
                                .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse("N/A");

        double cancellationRate = totalOrders == 0
                ? 0.0
                : Math.round(
                        cancelledOrders * 10000.0 / totalOrders)
                        / 100.0;

        response.put("status", "OK");
        response.put("totalOrdersAnalyzed", totalOrders);
        response.put("cancelledOrders", cancelledOrders);
        response.put("cancellationRatePercent", cancellationRate);
        response.put("peakHour", peakHour);
        response.put("demandByHour", demandByHour);
        response.put("cancellationsByDate", cancellationsByDate);
        response.put("missingShowTimeCount", missingShowTime);
        response.put("missingCancellationTimeCount",
                missingCancellationTime);

        response.put("note",
                "Demand is grouped by current show time. "
                        + "Date filters apply to booking creation dates. "
                        + "Cancellation dates use actual cancellation timestamps.");

        return response;
    }

    @Override
    public byte[] exportBoxOfficeReport(
            String format, LocalDate fromDate, LocalDate toDate) {

        validateDateRange(fromDate, toDate);

        String fmt = format == null
                ? "CSV"
                : format.trim().toUpperCase(Locale.ROOT);

        if (!"CSV".equals(fmt) && !"PDF".equals(fmt)) {
            throw new IllegalArgumentException(
                    "UNSUPPORTED_FORMAT: Please use CSV or PDF.");
        }

        Map<String, Object> analytics =
                getBoxOfficeAnalytics(fromDate, toDate, null, null);

        Map<String, Object> trends =
                getDemandAndCancellationTrends(fromDate, toDate);

        String occupancy = Boolean.TRUE.equals(
                analytics.get("occupancyAvailable"))
                        ? analytics.get("averageOccupancyRate") + "%"
                        : "N/A";

        if ("PDF".equals(fmt)) {

            return buildSimplePdf(List.of(
                    "BookMyShow M3 Box-Office Report",
                    "========================================",
                    "",
                    "From Date: " + analytics.get("fromDate"),
                    "To Date: " + analytics.get("toDate"),
                    "Status: " + analytics.get("status"),
                    "",
                    "BOX-OFFICE ANALYTICS",
                    "Total Orders: "
                            + analytics.getOrDefault("totalOrders", 0),
                    "Confirmed Bookings: "
                            + analytics.getOrDefault("confirmedBookings", 0),
                    "Cancelled Bookings: "
                            + analytics.getOrDefault("cancelledBookings", 0),
                    "Total Revenue: RM "
                            + analytics.getOrDefault("totalRevenue", 0.0),
                    "Average Occupancy: " + occupancy,
                    "",
                    "DEMAND AND CANCELLATION TRENDS",
                    "Peak Hour: "
                            + trends.getOrDefault("peakHour", "N/A"),
                    "Cancellation Rate: "
                            + trends.getOrDefault(
                                    "cancellationRatePercent", 0.0) + "%",
                    "",
                    "Generated At: " + LocalDateTime.now(),
                    "Source: Module 4 shared booking service",
                    "Revenue includes confirmed bookings only."
            ));
        }

        String csv =
                "FromDate,ToDate,Status,TotalOrders,"
                + "ConfirmedBookings,CancelledBookings,"
                + "TotalRevenueRM,AverageOccupancyPercent,"
                + "PeakHour,CancellationRatePercent\n"

                + analytics.get("fromDate") + ","
                + analytics.get("toDate") + ","
                + analytics.get("status") + ","
                + analytics.getOrDefault("totalOrders", 0) + ","
                + analytics.getOrDefault("confirmedBookings", 0) + ","
                + analytics.getOrDefault("cancelledBookings", 0) + ","
                + analytics.getOrDefault("totalRevenue", 0.0) + ","
                + (Boolean.TRUE.equals(analytics.get("occupancyAvailable"))
                        ? analytics.get("averageOccupancyRate")
                        : "N/A") + ","
                + trends.getOrDefault("peakHour", "N/A") + ","
                + trends.getOrDefault("cancellationRatePercent", 0.0)
                + "\n";

        return csv.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] buildSimplePdf(List<String> lines) {

        StringBuilder streamBuilder =
                new StringBuilder("BT\n/F1 11 Tf\n50 750 Td\n16 TL\n");

        for (String line : lines) {

            // Keep text compatible with the standard PDF font.
            String safeLine = line.replaceAll("[^\\x20-\\x7E]", "?");

            // Wrap long lines conservatively to fit the page.
            List<String> wrappedLines = new ArrayList<>();

            if (safeLine.isEmpty()) {
                wrappedLines.add("");
            } else {
                while (safeLine.length() > 75) {

                    int split = safeLine.lastIndexOf(' ', 75);

                    if (split <= 0) {
                        split = 75;
                    }

                    wrappedLines.add(
                            safeLine.substring(0, split));

                    safeLine = safeLine.substring(split).trim();
                }

                wrappedLines.add(safeLine);
            }

            for (String wrapped : wrappedLines) {

                String escaped = wrapped
                        .replace("\\", "\\\\")
                        .replace("(", "\\(")
                        .replace(")", "\\)");

                streamBuilder.append("(")
                        .append(escaped)
                        .append(") Tj\nT*\n");
            }
        }

        streamBuilder.append("ET\n");

        String stream = streamBuilder.toString();

        List<String> objects = List.of(
                "1 0 obj\n"
                        + "<< /Type /Catalog /Pages 2 0 R >>\n"
                        + "endobj\n",

                "2 0 obj\n"
                        + "<< /Type /Pages /Kids [3 0 R] /Count 1 >>\n"
                        + "endobj\n",

                "3 0 obj\n"
                        + "<< /Type /Page /Parent 2 0 R "
                        + "/MediaBox [0 0 612 792] "
                        + "/Contents 4 0 R "
                        + "/Resources << /Font << /F1 5 0 R >> >> >>\n"
                        + "endobj\n",

                "4 0 obj\n"
                        + "<< /Length "
                        + stream.getBytes(StandardCharsets.US_ASCII).length
                        + " >>\nstream\n"
                        + stream
                        + "endstream\nendobj\n",

                "5 0 obj\n"
                        + "<< /Type /Font /Subtype /Type1 "
                        + "/BaseFont /Helvetica >>\n"
                        + "endobj\n"
        );

        StringBuilder pdf = new StringBuilder("%PDF-1.4\n");

        List<Integer> offsets = new ArrayList<>();

        for (String object : objects) {

            offsets.add(
                    pdf.toString()
                            .getBytes(StandardCharsets.US_ASCII).length);

            pdf.append(object);
        }

        int xrefOffset = pdf.toString()
                .getBytes(StandardCharsets.US_ASCII).length;

        pdf.append("xref\n");
        pdf.append("0 ").append(objects.size() + 1).append("\n");
        pdf.append("0000000000 65535 f \n");

        for (int offset : offsets) {
            pdf.append(String.format(
                    Locale.ROOT, "%010d 00000 n \n", offset));
        }

        pdf.append("trailer\n");
        pdf.append("<< /Size ")
                .append(objects.size() + 1)
                .append(" /Root 1 0 R >>\n");

        pdf.append("startxref\n");
        pdf.append(xrefOffset).append("\n");
        pdf.append("%%EOF\n");

        return pdf.toString()
                .getBytes(StandardCharsets.US_ASCII);
    }
}