package com.example.bookmyshow.module3.service;

import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module3.model.NotificationLog;
import com.example.bookmyshow.module3.model.WaitlistEntry;
import com.example.bookmyshow.module3.repository.NotificationLogRepository;
import com.example.bookmyshow.module3.repository.WaitlistEntryRepository;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.example.bookmyshow.module2.api.HallOperationsService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class NotificationAnalyticsServiceImpl implements NotificationAnalyticsService {

    private final NotificationLogRepository notificationLogRepository;
    private final WaitlistEntryRepository waitlistEntryRepository;
    private final ObjectProvider<BookingOrderRepository> bookingOrderRepositoryProvider;
    private final ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider;
    private final ObjectProvider<HallOperationsService> hallOperationsServiceProvider;

    public NotificationAnalyticsServiceImpl(
            NotificationLogRepository notificationLogRepository,
            WaitlistEntryRepository waitlistEntryRepository,
            ObjectProvider<BookingOrderRepository> bookingOrderRepositoryProvider,
            ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider,
            ObjectProvider<HallOperationsService> hallOperationsServiceProvider) {
        this.notificationLogRepository = notificationLogRepository;
        this.waitlistEntryRepository = waitlistEntryRepository;
        this.bookingOrderRepositoryProvider = bookingOrderRepositoryProvider;
        this.authLoyaltyServiceProvider = authLoyaltyServiceProvider;
        this.hallOperationsServiceProvider = hallOperationsServiceProvider;
    }

    // M3.1: Pluggable simulated notification dispatcher
    @Override
    @Transactional
    public Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType, String message) {
        String normalizedChannel = (channel == null || channel.isBlank()) ? "IN_APP" : channel.toUpperCase(Locale.ROOT);
        String normalizedEvent = (eventType == null || eventType.isBlank()) ? "GENERAL" : eventType.toUpperCase(Locale.ROOT);
        String safeMessage = (message == null) ? "" : message;

        NotificationLog saved = notificationLogRepository.save(
                new NotificationLog(userId, normalizedChannel, normalizedEvent, "[SIMULATED / SANDBOX] " + safeMessage, "SIMULATED_SENT")
        );

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("notificationId", saved.getId());
        result.put("userId", saved.getUserId());
        result.put("channel", saved.getChannel());
        result.put("eventType", saved.getEventType());
        result.put("status", saved.getStatus());
        result.put("message", saved.getMessage());
        result.put("createdAt", saved.getCreatedAt().toString());
        return result;
    }

    // M3.2: Join waitlist (Gap 5)
    @Override
    @Transactional
    public Map<String, Object> joinWaitlist(int userId, int showId) {
        Optional<WaitlistEntry> existing = waitlistEntryRepository.findByUserIdAndShowIdAndStatus(userId, showId, "WAITING");
        WaitlistEntry entry = existing.orElseGet(() -> waitlistEntryRepository.save(new WaitlistEntry(userId, showId)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("waitlistId", entry.getId());
        result.put("userId", entry.getUserId());
        result.put("showId", entry.getShowId());
        result.put("status", entry.getStatus());
        result.put("alreadyEnrolled", existing.isPresent());
        result.put("joinedAt", entry.getJoinedAt().toString());
        return result;
    }

    // M3.2: Automatic seat-release alert (called by Module 4 after cancellation commits)
    @Override
    @Transactional
    public List <Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount) {
        if (releasedSeatCount <= 0) {
            return Collections.emptyList();
        }
        List<WaitlistEntry> waiting = waitlistEntryRepository.findByShowIdAndStatusOrderByJoinedAtAsc(showId, "WAITING");
        int limit = Math.min(releasedSeatCount, waiting.size());
        List <Map<String, Object>> alerts = new ArrayList<>();

        for (int i = 0; i < limit; i++) {
            WaitlistEntry entry = waiting.get(i);
            entry.setStatus("NOTIFIED");
            entry.setNotifiedAt(LocalDateTime.now());
            waitlistEntryRepository.save(entry);

            String msg = "Seats released for show ID " + showId + " (" + releasedSeatCount + " available). Book now!";
            Map<String, Object> notif = dispatchSimulatedNotification(entry.getUserId(), "EMAIL", "SEAT_RELEASE", msg);
            notif.put("waitlistId", entry.getId());
            notif.put("showId", showId);
            alerts.add(notif);
        }
        return alerts;
    }

    // M3.3: Multi-dimensional box-office revenue and occupancy analytics
    @Override
    public Map<String, Object> getBoxOfficeAnalytics(
            LocalDate fromDate,
            LocalDate toDate,
            Integer movieId,
            Integer theaterId) {

        Map<String, Object> response = new LinkedHashMap<>();

        BookingOrderRepository bookingRepo =
                bookingOrderRepositoryProvider.getIfAvailable();

        response.put("fromDate", fromDate != null ? fromDate.toString() : "ALL");
        response.put("toDate", toDate != null ? toDate.toString() : "ALL");
        response.put("movieIdFilter", movieId);
        response.put("theaterIdFilter", theaterId);

        if (bookingRepo == null) {
            response.put("status", "booking data unavailable");
            response.put("totalRevenue", 0.0);
            response.put("confirmedBookings", 0);
            response.put("cancelledBookings", 0);
            response.put("occupancyAvailable", false);
            response.put("averageOccupancyRate", null);
            response.put("occupancyShowCount", 0);
            return response;
        }

        List<BookingOrder> allBookings =
                bookingRepo.findAllByOrderByCreatedAtDesc();

        double totalRevenue = 0.0;
        long confirmedCount = 0;
        long cancelledCount = 0;

        Map<String, Double> revenueByMovie = new LinkedHashMap<>();
        Map<String, Double> revenueByTheater = new LinkedHashMap<>();

        // Collect unique shows within the selected booking date range
        Set<Integer> showIds = new LinkedHashSet<>();

        for (BookingOrder b : allBookings) {

            // Exclude records without a creation date when date filtering is applied
            if ((fromDate != null || toDate != null) && b.getCreatedAt() == null) {
                continue;
            }

            if (b.getCreatedAt() != null) {
                LocalDate bookingDate = b.getCreatedAt().toLocalDate();

                if (fromDate != null && bookingDate.isBefore(fromDate)) {
                    continue;
                }

                if (toDate != null && bookingDate.isAfter(toDate)) {
                    continue;
                }
            }

            if (b.getShowId() != null && b.getShowId() > 0) {
                showIds.add(b.getShowId());
            }

            String status = b.getStatus() == null
                    ? ""
                    : b.getStatus().toString().toUpperCase(Locale.ROOT);

            double paid = b.getTotalPaid() == null
                    ? 0.0
                    : b.getTotalPaid().doubleValue();

            if (status.contains("CANCEL")) {
                cancelledCount++;
            } else {
                confirmedCount++;
                totalRevenue += paid;

                String movie = b.getMovieName() == null
                        ? "Unknown" : b.getMovieName();

                String theater = b.getTheaterName() == null
                        ? "Unknown" : b.getTheaterName();

                revenueByMovie.merge(movie, paid, Double::sum);
                revenueByTheater.merge(theater, paid, Double::sum);
            }
        }

        // Calculate average occupancy using the existing M2 API
        HallOperationsService hallService =
                hallOperationsServiceProvider.getIfAvailable();

        List<Double> occupancyRates = new ArrayList<>();

        if (hallService != null) {
            for (Integer showId : showIds) {
                try {
                    double occupancy =
                            hallService.calculateHallOccupancyRate(showId);

                    if (Double.isFinite(occupancy)
                            && occupancy >= 0.0
                            && occupancy <= 100.0) {
                        occupancyRates.add(occupancy);
                    }
                } catch (Exception e) {
                    // Skip shows whose occupancy cannot be retrieved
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
                Math.round(totalRevenue * 100.0) / 100.0);

        response.put("revenueByMovie", revenueByMovie);
        response.put("revenueByTheater", revenueByTheater);

        response.put("occupancyAvailable", occupancyAvailable);
        response.put("averageOccupancyRate", averageOccupancy);
        response.put("occupancyShowCount", occupancyRates.size());

        response.put("occupancyNote",
                "Average occupancy of unique shows with booking records. "
                + "Shows without booking records are not included.");

        response.put("note",
                "Computed from BookingOrderRepository (excludes Ticket table).");

        return response;
    }

    // M3.4: Peak-hour demand and cancellation trend analysis
    @Override
    public Map<String, Object> getDemandAndCancellationTrends(LocalDate fromDate, LocalDate toDate) {
        Map<String, Object> response = new LinkedHashMap<>();
        BookingOrderRepository bookingRepo = bookingOrderRepositoryProvider.getIfAvailable();

        response.put("fromDate", fromDate != null ? fromDate.toString() : "ALL");
        response.put("toDate", toDate != null ? toDate.toString() : "ALL");

        if (bookingRepo == null) {
            response.put("status", "booking data unavailable");
            response.put("peakHour", "N/A");
            response.put("cancellationRatePercent", 0.0);
            return response;
        }

        List<BookingOrder> allBookings = bookingRepo.findAllByOrderByCreatedAtDesc();
        Map<String, Long> demandByHour = new TreeMap<>();
        long total = 0;
        long cancelled = 0;

        for (BookingOrder b : allBookings) {
            if (b.getCreatedAt() != null) {
                LocalDate bookingDate = b.getCreatedAt().toLocalDate();
                if (fromDate != null && bookingDate.isBefore(fromDate)) continue;
                if (toDate != null && bookingDate.isAfter(toDate)) continue;
            }

            total++;
            String status = b.getStatus() == null ? "" : b.getStatus().toString().toUpperCase(Locale.ROOT);
            if (status.contains("CANCEL")) {
                cancelled++;
            }

            LocalDateTime refTime = b.getShowDateTime() != null ? b.getShowDateTime() : b.getCreatedAt();
            if (refTime != null) {
                String hourBucket = String.format("%02d:00", refTime.getHour());
                demandByHour.merge(hourBucket, 1L, Long::sum);
            }
        }

        String peakHour = demandByHour.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("N/A");

        double cancellationRate = total == 0 ? 0.0 : Math.round((cancelled * 10000.0) / total) / 100.0;

        response.put("status", "OK");
        response.put("totalOrdersAnalyzed", total);
        response.put("cancelledOrders", cancelled);
        response.put("cancellationRatePercent", cancellationRate);
        response.put("peakHour", peakHour);
        response.put("demandByHour", demandByHour);
        return response;
    }

    // M3.5: On-demand CSV or PDF box-office report export
    @Override
    public byte[] exportBoxOfficeReport(String format, LocalDate fromDate, LocalDate toDate) {
        String fmt = (format == null) ? "CSV" : format.trim().toUpperCase(Locale.ROOT);
        Map<String, Object> analytics = getBoxOfficeAnalytics(fromDate, toDate, null, null);
        Map<String, Object> trends = getDemandAndCancellationTrends(fromDate, toDate);

        if ("PDF".equals(fmt)) {
            String summary = "BookMyShow M3 Box-Office Report (" + analytics.get("fromDate") + " to " + analytics.get("toDate") + ")"
                    + " | Confirmed: " + analytics.getOrDefault("confirmedBookings", 0)
                    + " | Cancelled: " + analytics.getOrDefault("cancelledBookings", 0)
                    + " | Revenue: RM " + analytics.getOrDefault("totalRevenue", 0.0)
                    + " | Peak Hour: " + trends.get("peakHour")
                    + " | Cancel Rate: " + trends.get("cancellationRatePercent") + "%";
            return buildSimplePdf(summary);
        }

        String csv = "FromDate,ToDate,Status,ConfirmedBookings,CancelledBookings,TotalRevenueRM,PeakHour,CancellationRatePercent\n"
                + analytics.get("fromDate") + ","
                + analytics.get("toDate") + ","
                + analytics.get("status") + ","
                + analytics.getOrDefault("confirmedBookings", 0) + ","
                + analytics.getOrDefault("cancelledBookings", 0) + ","
                + analytics.getOrDefault("totalRevenue", 0.0) + ","
                + trends.get("peakHour") + ","
                + trends.get("cancellationRatePercent") + "\n";
        return csv.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] buildSimplePdf(String text) {
        String escaped = text.replace("(", "\\(").replace(")", "\\)");
        String stream = "BT /F1 11 Tf 50 750 Td (" + escaped + ") Tj ET";
        String pdf = "%PDF-1.4\n"
                + "1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n"
                + "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n"
                + "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >> endobj\n"
                + "4 0 obj << /Length " + stream.length() + " >> stream\n" + stream + "\nendstream endobj\n"
                + "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n"
                + "trailer << /Root 1 0 R >>\n%%EOF";
        return pdf.getBytes(StandardCharsets.US_ASCII);
    }

    public boolean checkStaffRoleOptional(int userId, String role) {
        AuthLoyaltyService m5 = authLoyaltyServiceProvider.getIfAvailable();
        if (m5 == null) {
            return true; // Allowed & logged before M5 is merged
        }
        return m5.hasRole(userId, role);
    }
}