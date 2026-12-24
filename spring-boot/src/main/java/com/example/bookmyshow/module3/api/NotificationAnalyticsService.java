package com.example.bookmyshow.module3.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Pure Java service contract slot for Module 3: Notifications, Box-Office
 * Analytics and Reporting.
 * Assigned Owner: Lim Qian Hui (22091617).
 * Teammate implements this interface with a Spring @Service on branch
 * feature/module-3.
 */
public interface NotificationAnalyticsService {

    /** M3.1 Pluggable simulated notification dispatcher (email / in-app alerts). */
    Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType, String message);

    /** M3.2 Enrol a customer on the sold-out show waitlist (Gap 5). */
    Map<String, Object> joinWaitlist(int userId, int showId);

    /** M3.2 Sold-out show waitlist automatic seat-release alert. */
    List<Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount);

    /**
     * M3.3 Multi-dimensional box-office revenue and occupancy analytics dashboard.
     */
    Map<String, Object> getBoxOfficeAnalytics(LocalDate fromDate, LocalDate toDate, Integer movieId, Integer theaterId);

    /** M3.4 Peak-hour demand and cancellation trend analysis. */
    Map<String, Object> getDemandAndCancellationTrends(LocalDate fromDate, LocalDate toDate);

    /** M3.5 On-demand CSV or PDF box-office report export. */
    byte[] exportBoxOfficeReport(String format, LocalDate fromDate, LocalDate toDate);

    boolean checkStaffRoleOptional(int userId, String role);
}
