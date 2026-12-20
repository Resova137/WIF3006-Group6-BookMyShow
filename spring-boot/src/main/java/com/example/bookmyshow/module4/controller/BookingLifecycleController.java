package com.example.bookmyshow.module4.controller;

import com.example.bookmyshow.module4.dto.*;
import com.example.bookmyshow.module4.model.ConcessionItem;
import com.example.bookmyshow.module4.model.PromoCode;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/module4")
@Tag(name = "Module 4: Booking Lifecycle, Simulated Checkout & Concessions",
        description = "Niu Bingkun (22090512) — M4.1 Seat Hold, M4.2 Promo Engine, M4.3 Sandbox Checkout & QR, M4.4 Tiered Refund Cancellation, M4.5 F&B Combos")
public class BookingLifecycleController {

    private final BookingLifecycleService bookingLifecycleService;

    public BookingLifecycleController(BookingLifecycleService bookingLifecycleService) {
        this.bookingLifecycleService = bookingLifecycleService;
    }

    @GetMapping("/shows")
    @Operation(summary = "List shows with live seat availability, active holds and ShowSeat.foodAttached status")
    public List<ShowSummaryResponse> listShows() {
        return bookingLifecycleService.listShows();
    }

    @GetMapping("/users")
    @Operation(summary = "List available customers")
    public List<Map<String, Object>> listUsers() {
        return bookingLifecycleService.listUsers();
    }

    @GetMapping("/combos")
    @Operation(summary = "List available F&B concession combos (M4.5)")
    public List<ConcessionItem> listConcessions() {
        return bookingLifecycleService.listConcessions();
    }

    @GetMapping("/promos")
    @Operation(summary = "List configured promo codes including negative-test entries (M4.2)")
    public List<PromoCode> listPromoCodes() {
        return bookingLifecycleService.listPromoCodes();
    }

    @GetMapping("/policy")
    @Operation(summary = "Inspect externalised Module 4 hold TTL and tiered refund policy")
    public Map<String, Object> getPolicy() {
        return bookingLifecycleService.getPolicySummary();
    }

    @PostMapping("/holds")
    @Operation(summary = "M4.1: Acquire a timed atomic seat hold with concurrency double-booking guard")
    public ResponseEntity<SeatHoldResponse> createSeatHold(@Valid @RequestBody SeatHoldRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(bookingLifecycleService.createSeatHold(request));
    }

    @GetMapping("/holds/{holdToken}")
    @Operation(summary = "M4.1: Check seat hold status (triggers lazy expiry if expired)")
    public SeatHoldResponse getSeatHold(@PathVariable String holdToken) {
        return bookingLifecycleService.getSeatHold(holdToken);
    }

    @DeleteMapping("/holds/{holdToken}")
    @Operation(summary = "M4.1 Alternative Flow: Manually release an active seat hold")
    public SeatHoldResponse releaseSeatHold(@PathVariable String holdToken) {
        return bookingLifecycleService.releaseSeatHold(holdToken);
    }

    @PostMapping("/holds/expire-now")
    @Operation(summary = "M4.1: Trigger immediate sweep of expired seat holds")
    public Map<String, Object> expireNow() {
        int expired = bookingLifecycleService.expireStaleHolds();
        return Map.of("expiredCount", expired);
    }

    @PostMapping("/promos/validate")
    @Operation(summary = "M4.2: Validate promo code eligibility and preview discount")
    public PromoValidationResponse validatePromo(@Valid @RequestBody PromoValidationRequest request) {
        return bookingLifecycleService.validatePromo(request);
    }

    @PostMapping("/checkout")
    @Operation(summary = "M4.3 + M4.5: Simulated sandbox checkout (CARD/FPX/EWALLET), F&B combos, optional Module 5 pointsToRedeem and offline ZXing QR e-ticket")
    public ResponseEntity<CheckoutResponse> checkout(@Valid @RequestBody CheckoutRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(bookingLifecycleService.checkout(request));
    }

    @GetMapping("/bookings")
    @Operation(summary = "List all confirmed and cancelled Module 4 bookings")
    public List<CheckoutResponse> listBookings() {
        return bookingLifecycleService.listBookings();
    }

    @GetMapping("/bookings/{bookingReference}")
    @Operation(summary = "Retrieve e-ticket receipt and QR payload for a booking")
    public CheckoutResponse getBooking(@PathVariable String bookingReference) {
        return bookingLifecycleService.getBooking(bookingReference);
    }

    @PostMapping("/bookings/{bookingReference}/cancel")
    @Operation(summary = "M4.4: Policy-based ticket cancellation with tiered refund (80%/50%/0%) or 100% cinema-initiated refund and atomic seat release")
    public CancelBookingResponse cancelBooking(@PathVariable String bookingReference,
                                               @RequestBody(required = false) CancelBookingRequest request) {
        return bookingLifecycleService.cancelBooking(bookingReference,
                request != null ? request : new CancelBookingRequest());
    }
}
