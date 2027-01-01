package com.group6.bms.api.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Shared immutable DTO records exported by bookmyshow-api for cross-bundle OSGi service communication.
 */
public final class BookingModels {
    private BookingModels() {}

    public record SeatInfo(
            String seatNo,
            String seatType,
            int price,
            boolean available,
            boolean held,
            boolean foodAttached) {}

    public record ShowInfo(
            int showId,
            int movieId,
            String movieName,
            int theaterId,
            String theaterName,
            LocalDateTime showDateTime,
            long hoursUntilShow,
            List<SeatInfo> seats) {

        /** Backward-compatible 6-argument constructor (movieId = 0, theaterId = 0). */
        public ShowInfo(
                int showId,
                String movieName,
                String theaterName,
                LocalDateTime showDateTime,
                long hoursUntilShow,
                List<SeatInfo> seats) {
            this(showId, 0, movieName, 0, theaterName, showDateTime, hoursUntilShow, seats);
        }
    }

    public record SeatHoldDto(
            String holdToken,
            int userId,
            int showId,
            List<String> seatNumbers,
            BigDecimal seatSubtotal,
            String status,
            LocalDateTime createdAt,
            LocalDateTime expiresAt) {}

    public record PromoCheckResult(
            String code,
            boolean valid,
            String errorCode,
            String message,
            BigDecimal originalSubtotal,
            BigDecimal discountAmount,
            BigDecimal netPayable) {}

    public record ConcessionDto(
            String code,
            String name,
            String description,
            BigDecimal unitPrice) {}

    public record CheckoutReceipt(
            String bookingReference,
            String holdToken,
            int userId,
            int showId,
            String movieName,
            List<String> seatNumbers,
            BigDecimal seatSubtotal,
            String comboSummary,
            BigDecimal comboTotal,
            boolean foodAttached,
            String promoCode,
            BigDecimal discountAmount,
            int pointsRedeemed,
            BigDecimal loyaltyDiscountAmount,
            BigDecimal totalPaid,
            String paymentMethod,
            String paymentReference,
            String sandboxNotice,
            String qrPayload,
            String status,
            LocalDateTime createdAt,
            LocalDateTime cancelledAt) {

        /** Backward-compatible 20-argument constructor (createdAt = null, cancelledAt = null). */
        public CheckoutReceipt(
                String bookingReference,
                String holdToken,
                int userId,
                int showId,
                String movieName,
                List<String> seatNumbers,
                BigDecimal seatSubtotal,
                String comboSummary,
                BigDecimal comboTotal,
                boolean foodAttached,
                String promoCode,
                BigDecimal discountAmount,
                int pointsRedeemed,
                BigDecimal loyaltyDiscountAmount,
                BigDecimal totalPaid,
                String paymentMethod,
                String paymentReference,
                String sandboxNotice,
                String qrPayload,
                String status) {
            this(bookingReference, holdToken, userId, showId, movieName, seatNumbers, seatSubtotal,
                    comboSummary, comboTotal, foodAttached, promoCode, discountAmount,
                    pointsRedeemed, loyaltyDiscountAmount,
                    totalPaid, paymentMethod, paymentReference, sandboxNotice, qrPayload, status,
                    null, null);
        }

        /** Backward-compatible 18-argument constructor (pointsRedeemed = 0, loyaltyDiscountAmount = 0.00, createdAt = null, cancelledAt = null). */
        public CheckoutReceipt(
                String bookingReference,
                String holdToken,
                int userId,
                int showId,
                String movieName,
                List<String> seatNumbers,
                BigDecimal seatSubtotal,
                String comboSummary,
                BigDecimal comboTotal,
                boolean foodAttached,
                String promoCode,
                BigDecimal discountAmount,
                BigDecimal totalPaid,
                String paymentMethod,
                String paymentReference,
                String sandboxNotice,
                String qrPayload,
                String status) {
            this(bookingReference, holdToken, userId, showId, movieName, seatNumbers, seatSubtotal,
                    comboSummary, comboTotal, foodAttached, promoCode, discountAmount,
                    0, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    totalPaid, paymentMethod, paymentReference, sandboxNotice, qrPayload, status,
                    null, null);
        }
    }

    public record CancelReceipt(
            String bookingReference,
            String status,
            long hoursBeforeShow,
            String refundTierLabel,
            int refundPercent,
            boolean cinemaInitiated,
            BigDecimal totalPaidBasis,
            BigDecimal refundAmount,
            String refundReference,
            List<String> releasedSeats,
            boolean foodFlagReset,
            LocalDateTime cancelledAt) {

        /** Backward-compatible 11-argument constructor (cancelledAt = null). */
        public CancelReceipt(
                String bookingReference,
                String status,
                long hoursBeforeShow,
                String refundTierLabel,
                int refundPercent,
                boolean cinemaInitiated,
                BigDecimal totalPaidBasis,
                BigDecimal refundAmount,
                String refundReference,
                List<String> releasedSeats,
                boolean foodFlagReset) {
            this(bookingReference, status, hoursBeforeShow, refundTierLabel, refundPercent, cinemaInitiated,
                    totalPaidBasis, refundAmount, refundReference, releasedSeats, foodFlagReset, null);
        }

        /** Backward-compatible 10-argument constructor (cinemaInitiated = false, cancelledAt = null). */
        public CancelReceipt(
                String bookingReference,
                String status,
                long hoursBeforeShow,
                String refundTierLabel,
                int refundPercent,
                BigDecimal totalPaidBasis,
                BigDecimal refundAmount,
                String refundReference,
                List<String> releasedSeats,
                boolean foodFlagReset) {
            this(bookingReference, status, hoursBeforeShow, refundTierLabel, refundPercent, false,
                    totalPaidBasis, refundAmount, refundReference, releasedSeats, foodFlagReset, null);
        }
    }

    public record PolicySnapshot(
            long holdTtlSeconds,
            long tierHighHours,
            int tierHighRefundPercent,
            long tierMidHours,
            int tierMidRefundPercent,
            int tierLowRefundPercent) {}
}
