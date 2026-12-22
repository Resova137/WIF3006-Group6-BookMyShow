// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import com.example.bookmyshow.module2.enums.SeatState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** M2.2 Seat map for one show: every seat with its state, grouped by row, plus totals. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatMapResponse {

    private int showId;
    private String movieName;
    private String theaterName;
    private LocalDateTime startTime;
    /** M2.4 SCHEDULED, RESCHEDULED or CANCELLED. */
    private String showStatus;

    private int totalSeats;
    private int availableSeats;
    private int heldSeats;
    private int bookedSeats;
    private int blockedSeats;

    private List<SeatRow> rows;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeatRow {
        /** Row label, e.g. "1" for seats 1A–1F. */
        private String row;
        private List<SeatCell> seats;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeatCell {
        private String seatNo;
        private String seatType;
        private int basePrice;
        /** M2.3 Dynamic price if booked right now (only for AVAILABLE seats of a show not yet started). */
        private BigDecimal currentPrice;
        private SeatState state;
        /** Only set for blocked seats. */
        private String blockNote;
    }
}
