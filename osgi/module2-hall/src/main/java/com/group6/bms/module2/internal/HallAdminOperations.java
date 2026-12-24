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

    // ---------- M2.2 Seat map and seat blocking ----------

    /** M2.2 Block (MAINTENANCE / VIP) or unblock seats. All-or-nothing. Same as POST /shows/{id}/seat-blocks. */
    Map<String, Object> changeSeatBlocks(int showId, List<String> seatNos, String reason, String note,
                                         boolean blocked, Integer requestedByUserId);

    /** M2.2 Every seat of a show with its state, grouped by row. Same as GET /shows/{id}/seat-map. */
    Map<String, Object> getSeatMap(int showId);

    /** M2.2 Block and unblock history of a show, newest first. Same as GET /shows/{id}/seat-blocks/history. */
    List<Map<String, Object>> getSeatBlockHistory(int showId);

    // ---------- M2.3 Dynamic pricing ----------

    /** M2.3 Price breakdown for one seat (base price, rules applied, final price). Same as GET /pricing/quote. */
    Map<String, Object> getPriceQuote(int showId, String seatNo, LocalDateTime bookingTime);

    /** M2.3 The pricing rules in force right now (they can be changed live through ConfigAdmin). */
    Map<String, Object> getPricingRules();

    // ---------- M2.4 Show cancellation and rescheduling ----------

    /** M2.4 Confirmed bookings of a show (also in the shared contract). Same as GET /shows/{id}/affected-bookings. */
    List<String> detectAffectedBookings(int showId);

    /** M2.4 Cancel a show; every confirmed booking gets a 100% refund through Module 4. Same as POST /shows/{id}/cancel. */
    Map<String, Object> cancelShow(int showId, String reason, Integer requestedByUserId);

    /** M2.4 Move a show to a new time if the hall is free then. Same as POST /shows/{id}/reschedule. */
    Map<String, Object> rescheduleShow(int showId, LocalDateTime newStartTime, Integer bufferMinutes,
                                       String reason, Integer requestedByUserId);

    /** M2.4 Cancel / reschedule history of a show, newest first. Same as GET /shows/{id}/changes. */
    List<Map<String, Object>> getShowChanges(int showId);

    // ---------- M2.5 Occupancy and utilisation ----------

    /** M2.5 How full a show is (booked / sellable seats). Same as GET /shows/{id}/occupancy. */
    Map<String, Object> getOccupancy(int showId);

    /** M2.5 How busy a hall is on a day (screening minutes / opening minutes). Same as GET /theaters/{id}/utilisation. */
    Map<String, Object> getHallUtilisation(int hallId, LocalDate date);

    /** Which other modules are plugged in right now, and the current settings. */
    Map<String, Object> getStatus();
}
