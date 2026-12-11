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
    BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime);
    List<Integer> detectAffectedBookings(int showId);
    double calculateHallOccupancyRate(int showId);
}
