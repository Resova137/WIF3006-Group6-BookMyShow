package com.example.bookmyshow.module4.service;

import com.example.bookmyshow.module4.dto.*;
import com.example.bookmyshow.module4.model.ConcessionItem;
import com.example.bookmyshow.module4.model.PromoCode;

import java.util.List;
import java.util.Map;

/**
 * Service interface for Module 4: Booking Lifecycle, Simulated Checkout and Concessions.
 * Covers non-CRUD use cases M4.1 through M4.5.
 */
public interface BookingLifecycleService {

    /** M4.1: Acquire a timed seat hold atomically with concurrency double-booking guard. */
    SeatHoldResponse createSeatHold(SeatHoldRequest request);

    /** M4.1: Inspect an existing hold, applying lazy expiry if past its expiry timestamp. */
    SeatHoldResponse getSeatHold(String holdToken);

    /** M4.1 (Alternative Flow): Manually release an active seat hold before checkout. */
    SeatHoldResponse releaseSeatHold(String holdToken);

    /** M4.1: Expire all active holds past their expiry time; returns count expired. */
    int expireStaleHolds();

    /** M4.2: Validate promo code eligibility and calculate discount preview. */
    PromoValidationResponse validatePromo(PromoValidationRequest request);

    /** M4.3 + M4.5 + Link 3a/3b: Complete sandbox checkout with optional F&B combos, promo code, loyalty points redemption and offline QR e-ticket. */
    CheckoutResponse checkout(CheckoutRequest request);

    /** M4.4 + Gap 4 + Link 4: Cancel confirmed booking with tiered refund (80%/50%/0%) or 100% cinema-initiated refund and atomic seat release. */
    CancelBookingResponse cancelBooking(String bookingReference, CancelBookingRequest request);

    /** Query helpers for UI, Swagger and tests. */
    List<ShowSummaryResponse> listShows();

    List<Map<String, Object>> listUsers();

    List<ConcessionItem> listConcessions();

    List<PromoCode> listPromoCodes();

    List<CheckoutResponse> listBookings();

    CheckoutResponse getBooking(String bookingReference);

    Map<String, Object> getPolicySummary();
}
