package com.group6.bms.api.module4;

import com.group6.bms.api.dto.BookingModels.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * OSGi service contract for Module 4: Booking Lifecycle, Simulated Checkout and Concessions.
 * Owner: Niu Bingkun (22090512).
 * Exported by bookmyshow-api; implemented privately by module4-booking via OSGi Declarative Services.
 */
public interface BookingLifecycleService {

    /** M4.1: Acquire a timed atomic seat hold with concurrency protection. */
    SeatHoldDto createSeatHold(int userId, int showId, List<String> seatNumbers, Long ttlSecondsOverride);

    /** M4.1: Retrieve hold status (triggers lazy expiry if expired). */
    SeatHoldDto getSeatHold(String holdToken);

    /** M4.1 (Alternative Flow): Manually release an active hold. */
    SeatHoldDto releaseSeatHold(String holdToken);

    /** M4.1: Sweep expired holds immediately; returns count expired. */
    int expireStaleHolds();

    /** M4.2: Validate promo code eligibility and preview discount. */
    PromoCheckResult validatePromo(String code, BigDecimal subtotal, boolean hasCombo);

    /** M4.3 + M4.5: Sandbox checkout (CARD/FPX/EWALLET) with F&B combos, promo code and offline QR payload. */
    CheckoutReceipt checkout(String holdToken, String paymentMethod, String paymentDetails,
                             String promoCode, Map<String, Integer> comboQuantities);

    /** M4.4: Policy-based cancellation with tiered refund (on total paid incl. F&B) and atomic seat release. */
    CancelReceipt cancelBooking(String bookingReference, String reason);

    /** Query helpers for Gogo CLI and OSGi integration tests. */
    List<ShowInfo> listShows();

    List<ConcessionDto> listConcessions();

    List<CheckoutReceipt> listBookings();

    PolicySnapshot getPolicy();
}
