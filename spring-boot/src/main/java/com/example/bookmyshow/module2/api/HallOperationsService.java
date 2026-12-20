package com.example.bookmyshow.module2.api;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Pure Java service contract slot for Module 2: Hall Operations, Smart Scheduling and Dynamic Pricing.
 * Assigned Owner: Elysia Yung Shi Xi (23004935).
 * Teammate implements this interface with a Spring @Service on branch feature/module-2.
 */
public interface HallOperationsService {

    /** M2.1 Showtime conflict and cleaning-buffer overlap validation per hall. */
    boolean hasSchedulingConflict(int theaterId, LocalDateTime startTime, int durationMinutes, int bufferMinutes);

    /** M2.2 Interactive seat map with maintenance or VIP seat blocking. */
    Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked);

    /** M2.2 (Gap 7) Check whether a specific seat is currently blocked for maintenance or VIP use. */
    boolean isSeatBlocked(int showId, String seatNo);

    /** M2.3 Dynamic ticket pricing engine (weekend/peak hours, early-bird discount, seat tier). */
    BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime);

    /** M2.4 Show cancellation or rescheduling with affected-booking detection (returns booking references). */
    List<String> detectAffectedBookings(int showId);

    /** M2.5 Automated hall occupancy and utilisation calculation. */
    double calculateHallOccupancyRate(int showId);
}
