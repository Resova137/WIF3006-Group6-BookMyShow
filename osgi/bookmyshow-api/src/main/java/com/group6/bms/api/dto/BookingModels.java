package com.group6.bms.api.dto;

import java.math.BigDecimal;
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
            String movieName,
            String theaterName,
            LocalDateTime showDateTime,
            long hoursUntilShow,
            List<SeatInfo> seats) {}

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
            BigDecimal totalPaid,
            String paymentMethod,
            String paymentReference,
            String sandboxNotice,
            String qrPayload,
            String status) {}

    public record CancelReceipt(
            String bookingReference,
            String status,
            long hoursBeforeShow,
            String refundTierLabel,
            int refundPercent,
            BigDecimal totalPaidBasis,
            BigDecimal refundAmount,
            String refundReference,
            List<String> releasedSeats,
            boolean foodFlagReset) {}

    public record PolicySnapshot(
            long holdTtlSeconds,
            long tierHighHours,
            int tierHighRefundPercent,
            long tierMidHours,
            int tierMidRefundPercent,
            int tierLowRefundPercent) {}
}
