package com.group6.bms.api.module2;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Pure OSGi service interface slot for Module 2: Hall Operations, Smart Scheduling and Dynamic Pricing.
 * Assigned Owner: Elysia Yung Shi Xi (23004935).
 */
public interface HallOperationsService {
    boolean hasSchedulingConflict(int theaterId, LocalDateTime startTime, int durationMinutes, int bufferMinutes);
    Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked);
    /** M2.2 (Gap 7) Check whether a specific seat is currently blocked for maintenance or VIP use. */
    boolean isSeatBlocked(int showId, String seatNo);
    BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime);
    /** M2.4 Affected booking references for a cancelled or rescheduled show. */
    List<String> detectAffectedBookings(int showId);
    double calculateHallOccupancyRate(int showId);
}
