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
import com.example.bookmyshow.Repository.ShowRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
    private final ShowRepository showRepository;

    public NotificationAnalyticsServiceImpl(
            ShowRepository showRepository,
            NotificationLogRepository notificationLogRepository,
            WaitlistEntryRepository waitlistEntryRepository,
            ObjectProvider<BookingOrderRepository> bookingOrderRepositoryProvider,
            ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider,
            ObjectProvider<HallOperationsService> hallOperationsServiceProvider) {

        this.showRepository = showRepository;
        this.notificationLogRepository = notificationLogRepository;
        this.waitlistEntryRepository = waitlistEntryRepository;
        this.bookingOrderRepositoryProvider = bookingOrderRepositoryProvider;
        this.authLoyaltyServiceProvider = authLoyaltyServiceProvider;
        this.hallOperationsServiceProvider = hallOperationsServiceProvider;
    }

    // M3.1: Pluggable simulated notification dispatcher
    @Override
    @Transactional
    public Map<String, Object> dispatchSimulatedNotification(
            int userId, String channel, String eventType, String message) {

        String normalizedChannel = (channel == null || channel.isBlank())
                ? "IN_APP"
                : channel.trim().toUpperCase(Locale.ROOT);

        String normalizedEvent = (eventType == null || eventType.isBlank())
                ? "GENERAL"
                : eventType.trim().toUpperCase(Locale.ROOT);

        String prefix = "[SIMULATED / SANDBOX] ";
        String safeMessage = message == null ? "" : message;

        // NotificationLog.message has a maximum length of 1000.
        int maxMessageLength = 1000 - prefix.length();

        if (safeMessage.length() > maxMessageLength) {
            safeMessage = safeMessage.substring(0, maxMessageLength);

            // Avoid cutting a Unicode surrogate pair in half.
            if (!safeMessage.isEmpty()
                    && Character.isHighSurrogate(
                            safeMessage.charAt(safeMessage.length() - 1))) {
                safeMessage = safeMessage.substring(0, safeMessage.length() - 1);
            }
        }

        String finalMessage = prefix + safeMessage;

        NotificationLog saved = notificationLogRepository.save(
                new NotificationLog(
                        userId,
                        normalizedChannel,
                        normalizedEvent,
                        finalMessage,
                        "SIMULATED_SENT"));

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

        // Lock the show row to serialize concurrent waitlist requests.
        com.example.bookmyshow.Models.Show show = showRepository
                .findByIdForUpdate(showId)
                .orElseThrow(() -> new IllegalArgumentException("Show not found: " + showId));

        List<com.example.bookmyshow.Models.ShowSeat> seats = show.getShowSeatList();

        if (seats == null || seats.isEmpty()) {
            throw new IllegalStateException(
                    "Cannot join waitlist: show has no configured seats.");
        }

        boolean hasAvailableSeats = seats.stream()
                .anyMatch(com.example.bookmyshow.Models.ShowSeat::isAvailable);

        if (hasAvailableSeats) {
            throw new IllegalStateException(
                    "Cannot join waitlist: seats are still available.");
        }

        // Check for an existing WAITING entry after acquiring the lock.
        Optional<WaitlistEntry> existing = waitlistEntryRepository.findByUserIdAndShowIdAndStatus(
                userId, showId, "WAITING");

        WaitlistEntry entry = existing.orElseGet(() -> waitlistEntryRepository.save(
                new WaitlistEntry(userId, showId)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("waitlistId", entry.getId());
        result.put("userId", entry.getUserId());
        result.put("showId", entry.getShowId());
        result.put("status", entry.getStatus());
        result.put("alreadyEnrolled", existing.isPresent());
        result.put("joinedAt", entry.getJoinedAt().toString());

        return result;
    }

    // M3.2: Automatic seat-release alert (called by Module 4 after cancellation
    // commits)
    @Override
    @Transactional
    public List<Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount) {
        if (releasedSeatCount <= 0) {
            return Collections.emptyList();
        }
        List<WaitlistEntry> waiting = waitlistEntryRepository.findByShowIdAndStatusOrderByJoinedAtAsc(showId,
                "WAITING");
        int limit = Math.min(releasedSeatCount, waiting.size());
        List<Map<String, Object>> alerts = new ArrayList<>();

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

        BookingOrderRepository bookingRepo = bookingOrderRepositoryProvider.getIfAvailable();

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

        List<BookingOrder> allBookings = bookingRepo.findAllByOrderByCreatedAtDesc();

        /*
         * Resolve show relationships only when movie or theater
         * filtering is requested.
         */
        Map<Integer, com.example.bookmyshow.Models.Show> showsById = new HashMap<>();

        if (movieId != null || theaterId != null) {
            for (com.example.bookmyshow.Models.Show show : showRepository.findAll()) {
                showsById.put(show.getId(), show);
            }
        }

        double totalRevenue = 0.0;
        long confirmedCount = 0;
        long cancelledCount = 0;

        Map<String, Double> revenueByMovie = new LinkedHashMap<>();
        Map<String, Double> revenueByTheater = new LinkedHashMap<>();

        // Unique shows from matching confirmed bookings only.
        Set<Integer> showIds = new LinkedHashSet<>();

        for (BookingOrder b : allBookings) {

            // Apply booking creation-date filter.
            if ((fromDate != null || toDate != null)
                    && b.getCreatedAt() == null) {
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

            // Apply movie and theater filters using Show relationships.
            if (movieId != null || theaterId != null) {

                if (b.getShowId() == null) {
                    continue;
                }

                com.example.bookmyshow.Models.Show show = showsById.get(b.getShowId());

                // Exclude bookings whose show cannot be resolved.
                if (show == null) {
                    continue;
                }

                if (movieId != null
                        && (show.getMovie() == null
                                || show.getMovie().getId() != movieId)) {
                    continue;
                }

                if (theaterId != null
                        && (show.getTheater() == null
                                || show.getTheater().getId() != theaterId)) {
                    continue;
                }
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

                // Only confirmed bookings contribute their show
                // to the occupancy calculation.
                if (b.getShowId() != null && b.getShowId() > 0) {
                    showIds.add(b.getShowId());
                }

                String movie = b.getMovieName() == null
                        ? "Unknown"
                        : b.getMovieName();

                String theater = b.getTheaterName() == null
                        ? "Unknown"
                        : b.getTheaterName();

                revenueByMovie.merge(movie, paid, Double::sum);
                revenueByTheater.merge(theater, paid, Double::sum);
            }
        }

        // Calculate average occupancy using the existing M2 API.
        HallOperationsService hallService = hallOperationsServiceProvider.getIfAvailable();

        List<Double> occupancyRates = new ArrayList<>();

        if (hallService != null) {
            for (Integer showId : showIds) {
                try {
                    double occupancy = hallService.calculateHallOccupancyRate(showId);

                    if (Double.isFinite(occupancy)
                            && occupancy >= 0.0
                            && occupancy <= 100.0) {
                        occupancyRates.add(occupancy);
                    }
                } catch (Exception e) {
                    // Skip shows whose occupancy cannot be retrieved.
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
            averageOccupancy = Math.round(averageOccupancy * 100.0) / 100.0;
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
                "Average occupancy of unique shows with confirmed bookings. "
                        + "Cancelled-only shows are excluded.");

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
                if (fromDate != null && bookingDate.isBefore(fromDate))
                    continue;
                if (toDate != null && bookingDate.isAfter(toDate))
                    continue;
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
            String summary = "BookMyShow M3 Box-Office Report (" + analytics.get("fromDate") + " to "
                    + analytics.get("toDate") + ")"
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
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {

            final float margin = 50;
            final float fontSize = 11;
            final float leading = 16;

            PDType1Font font = PDType1Font.HELVETICA;
            PDRectangle pageSize = PDRectangle.LETTER;

            // Keep the report text compatible with the standard PDF font.
            String safeText = text.replaceAll("[^\\x20-\\x7E]", "?");

            float maxWidth = pageSize.getWidth() - (2 * margin);

            List<String> lines = wrapPdfText(
                    safeText, font, fontSize, maxWidth);

            PDPage page = new PDPage(pageSize);
            document.addPage(page);

            PDPageContentStream contentStream = new PDPageContentStream(document, page);

            float y = pageSize.getHeight() - margin;

            contentStream.beginText();
            contentStream.setFont(PDType1Font.HELVETICA_BOLD, 14);
            contentStream.newLineAtOffset(margin, y);
            contentStream.showText("BookMyShow M3 Box-Office Report");
            contentStream.endText();

            y -= 30;

            contentStream.beginText();
            contentStream.setFont(font, fontSize);
            contentStream.newLineAtOffset(margin, y);

            for (String line : lines) {
                if (y < margin) {
                    contentStream.endText();
                    contentStream.close();

                    page = new PDPage(pageSize);
                    document.addPage(page);

                    contentStream = new PDPageContentStream(document, page);
                    y = pageSize.getHeight() - margin;

                    contentStream.beginText();
                    contentStream.setFont(font, fontSize);
                    contentStream.newLineAtOffset(margin, y);
                }

                contentStream.showText(line);
                contentStream.newLineAtOffset(0, -leading);
                y -= leading;
            }

            contentStream.endText();
            contentStream.close();

            // PDFBox generates the correct PDF structure, xref and startxref.
            document.save(outputStream);

            return outputStream.toByteArray();

        } catch (IOException e) {
            throw new IllegalStateException(
                    "Failed to generate box-office PDF report.", e);
        }
    }

    private List<String> wrapPdfText(
            String text,
            PDType1Font font,
            float fontSize,
            float maxWidth) throws IOException {

        List<String> lines = new ArrayList<>();
        StringBuilder currentLine = new StringBuilder();

        for (String word : text.split("\\s+")) {
            String candidate = currentLine.length() == 0
                    ? word
                    : currentLine + " " + word;

            float width = font.getStringWidth(candidate)
                    / 1000f * fontSize;

            if (width > maxWidth && currentLine.length() > 0) {
                lines.add(currentLine.toString());
                currentLine = new StringBuilder(word);
            } else {
                currentLine = new StringBuilder(candidate);
            }
        }

        if (currentLine.length() > 0) {
            lines.add(currentLine.toString());
        }

        return lines;
    }

    @Override
    public boolean checkStaffRoleOptional(int userId, String role) {
        AuthLoyaltyService m5 = authLoyaltyServiceProvider.getIfAvailable();

        // M5 is integrated. Fail closed if the service is unavailable.
        if (m5 == null) {
            return false;
        }

        return m5.hasRole(userId, role);
    }
}