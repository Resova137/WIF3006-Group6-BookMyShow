// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * M2.5 How full one show is.
 * Occupancy = booked seats / sellable seats x 100, where sellable seats = all seats minus blocked seats.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OccupancyResponse {

    private int showId;
    private String movieName;
    private String theaterName;
    private LocalDateTime startTime;
    /** SCHEDULED, RESCHEDULED or CANCELLED. */
    private String showStatus;

    private int totalSeats;
    private int blockedSeats;
    private int sellableSeats;
    private int bookedSeats;
    /** Seats in a customer's checkout right now (not counted as booked). */
    private int heldSeats;
    private int availableSeats;

    /** 0 to 100, one decimal place. */
    private double occupancyPercent;
    /** LOW (under 30%), MEDIUM (30-69%), HIGH (70-99%), SOLD_OUT, or CANCELLED. */
    private String occupancyLevel;

    /** Total paid on this show's confirmed bookings (from Module 4). */
    private BigDecimal confirmedRevenue;
}
