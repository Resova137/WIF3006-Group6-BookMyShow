// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** M2.4 Result of cancelling or rescheduling a show, with the bookings it affected. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowChangeResponse {

    private int showId;
    /** CANCELLED or RESCHEDULED. */
    private String changeType;
    private String movieName;

    private LocalDateTime oldStartTime;
    private LocalDateTime newStartTime;
    private String reason;

    /** Booking references of the confirmed bookings for this show. */
    private List<String> affectedBookings;

    /** Full refunds issued through Module 4 (cancellation only). */
    private List<RefundLine> refunds;
    /** Bookings that could not be refunded, with the reason. */
    private List<String> refundFailures;

    /** Customer alerts sent through Module 3, and alerts skipped because Module 3 is unavailable or failed. */
    private int notificationsSent;
    private int notificationsSkipped;

    private String message;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RefundLine {
        private String bookingReference;
        private int refundPercent;
        private BigDecimal refundAmount;
    }
}
