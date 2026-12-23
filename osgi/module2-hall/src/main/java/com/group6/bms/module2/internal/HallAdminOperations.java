// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Extra staff operations of Module 2 that are NOT part of the shared contract.
 *
 * The shared contract other modules use is {@code HallOperationsService} (exported by bookmyshow-api).
 * This interface lives in Module 2's private package, so only classes inside the module2-hall bundle
 * (e.g. the m2: Gogo commands) can use it. Other bundles cannot even load it: OSGi encapsulation.
 *
 * It plays the same role as the REST endpoints of the Spring Boot version (HallOperationsController).
 */
public interface HallAdminOperations {

    // ---------- M2.1 Smart scheduling ----------

    /** M2.1 Halls known to Module 2 (id, name, cinema, seat count). */
    List<Map<String, Object>> listHalls();

    /** M2.1 Check a time slot without saving anything. Same as POST /schedule/check in Spring Boot. */
    Map<String, Object> checkSchedule(int hallId, String movieName, LocalDateTime startTime,
                                      int durationMinutes, Integer bufferMinutes);

    /** M2.1 Schedule a new show if the slot is free. Same as POST /shows in Spring Boot. */
    Map<String, Object> scheduleShow(int hallId, String movieName, LocalDateTime startTime, int durationMinutes,
                                     Integer bufferMinutes, int classicPrice, int premiumPrice,
                                     Integer requestedByUserId);

    /** M2.1 One hall's shows on a date, with end times and cleaning gaps. */
    List<Map<String, Object>> getHallSchedule(int hallId, LocalDate date);
}
