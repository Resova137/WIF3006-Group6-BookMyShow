// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Simple stand-ins for Module 4 and Module 5, so Module 2's OSGi code can be tested
 * without starting Felix. In the real container these come from the OSGi Service Registry.
 */
final class FakeModules {

    private FakeModules() {}

    /** A Module 4 show with Module 4's OSGi seat layout: 1A-1F classic RM 18, 2A-2F premium RM 28. */
    static ShowInfo show(int showId, String movie, String theater, LocalDateTime start, String... bookedSeats) {
        List<String> booked = List.of(bookedSeats);
        List<SeatInfo> seats = new ArrayList<>();
        for (char c = 'A'; c <= 'F'; c++) {
            seats.add(new SeatInfo("1" + c, "CLASSIC", 18, !booked.contains("1" + c), false, false));
        }
        for (char c = 'A'; c <= 'F'; c++) {
            seats.add(new SeatInfo("2" + c, "PREMIUM", 28, !booked.contains("2" + c), false, false));
        }
        return new ShowInfo(showId, movie, theater, start, 0, seats);
    }

    /** Same show, with some seats held by a customer in checkout. */
    static ShowInfo withHeld(ShowInfo show, String... heldSeats) {
        List<String> held = List.of(heldSeats);
        List<SeatInfo> seats = show.seats().stream()
                .map(s -> new SeatInfo(s.seatNo(), s.seatType(), s.price(), s.available(),
                        held.contains(s.seatNo()), s.foodAttached()))
                .toList();
        return new ShowInfo(show.showId(), show.movieName(), show.theaterName(), show.showDateTime(),
                show.hoursUntilShow(), seats);
    }

    /** A Module 4 booking (CheckoutReceipt) for a show. */
    static CheckoutReceipt booking(String ref, int userId, int showId, String status, String... seats) {
        return new CheckoutReceipt(ref, "HOLD-" + ref, userId, showId, "Movie", List.of(seats),
                new BigDecimal("18.00"), "", BigDecimal.ZERO, false, null, BigDecimal.ZERO,
                new BigDecimal("18.00"), "CARD", "PAY-" + ref, "[SANDBOX]", "QR", status);
    }

    /** Fake Module 4: returns the shows and bookings the test gives it, and records cancellations. */
    static final class FakeModule4 implements BookingLifecycleService {
        final List<ShowInfo> shows = new CopyOnWriteArrayList<>();
        final List<CheckoutReceipt> bookings = new CopyOnWriteArrayList<>();
        final List<String> cancelledRefs = new CopyOnWriteArrayList<>();
        final Set<String> failRefs = ConcurrentHashMap.newKeySet();
        final List<String> timeUpdates = new CopyOnWriteArrayList<>();
        boolean refuseTimeUpdates;
        int listShowsCalls;

        @Override public List<ShowInfo> listShows() {
            listShowsCalls++;
            return List.copyOf(shows);
        }

        @Override public List<CheckoutReceipt> listBookings() {
            return List.copyOf(bookings);
        }

        @Override public CancelReceipt cancelBooking(String bookingReference, String reason, boolean cinemaInitiated) {
            if (failRefs.contains(bookingReference)) {
                throw new IllegalStateException("BOOKING_ALREADY_CANCELLED: Booking " + bookingReference + " already cancelled.");
            }
            cancelledRefs.add(bookingReference);
            return new CancelReceipt(bookingReference, "CANCELLED", 0, "CINEMA", cinemaInitiated ? 100 : 0,
                    cinemaInitiated, BigDecimal.TEN, BigDecimal.TEN, "REFUND-" + bookingReference, List.of(), false);
        }

        @Override public boolean updateShowDateTime(int showId, LocalDateTime newStartTime) {
            if (refuseTimeUpdates) {
                throw new IllegalStateException("Module 4 unavailable");
            }
            timeUpdates.add(showId + "@" + newStartTime);
            return shows.stream().anyMatch(s -> s.showId() == showId);
        }

        // Not needed by Module 2
        @Override public SeatHoldDto createSeatHold(int u, int s, List<String> seats, Long ttl) { throw new UnsupportedOperationException(); }
        @Override public SeatHoldDto getSeatHold(String t) { throw new UnsupportedOperationException(); }
        @Override public SeatHoldDto releaseSeatHold(String t) { throw new UnsupportedOperationException(); }
        @Override public int expireStaleHolds() { return 0; }
        @Override public PromoCheckResult validatePromo(String c, BigDecimal s, boolean combo) { throw new UnsupportedOperationException(); }
        @Override public CheckoutReceipt checkout(String t, String m, String d, String p, Map<String, Integer> c, int pts) { throw new UnsupportedOperationException(); }
        @Override public List<ConcessionDto> listConcessions() { return List.of(); }
        @Override public PolicySnapshot getPolicy() { throw new UnsupportedOperationException(); }
    }

    /** Fake Module 3: records every alert it is asked to send. */
    static final class FakeModule3 implements NotificationAnalyticsService {
        final List<String> sent = new CopyOnWriteArrayList<>(); // "userId:eventType"

        @Override public Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType, String message) {
            sent.add(userId + ":" + eventType);
            return Map.of("userId", userId, "status", "SENT");
        }
        @Override public Map<String, Object> joinWaitlist(int u, int s) { return Map.of(); }
        @Override public List<Map<String, Object>> notifyWaitlistOnSeatRelease(int s, int n) { return List.of(); }
        @Override public Map<String, Object> getBoxOfficeAnalytics(LocalDate f, LocalDate t, Integer m, Integer th) { return Map.of(); }
        @Override public Map<String, Object> getDemandAndCancellationTrends(LocalDate f, LocalDate t) { return Map.of(); }
        @Override public byte[] exportBoxOfficeReport(String fmt, LocalDate f, LocalDate t) { return new byte[0]; }
    }

    /** Fake Module 5: says yes or no to every role check. */
    static final class FakeModule5 implements AuthLoyaltyService {
        final boolean isStaff;

        FakeModule5(boolean isStaff) {
            this.isStaff = isStaff;
        }

        @Override public boolean hasRole(int userId, String requiredRole) { return isStaff; }
        @Override public Map<String, Object> authenticateAndIssueToken(String e, String p) { return Map.of(); }
        @Override public Map<String, Object> accrueLoyaltyPoints(int u, BigDecimal a) { return Map.of(); }
        @Override public BigDecimal redeemPointsForDiscount(int u, int p) { return BigDecimal.ZERO; }
        @Override public List<Map<String, Object>> setAccountActiveAndGetAudit(int u, boolean a, String r) { return List.of(); }
    }
}
