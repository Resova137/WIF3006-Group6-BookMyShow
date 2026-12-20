package com.group6.bms.api.module3;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Pure OSGi service interface slot for Module 3: Notifications, Box-Office Analytics and Reporting.
 * Assigned Owner: Lim Qian Hui (22091617).
 */
public interface NotificationAnalyticsService {
    Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType, String message);
    /** M3.2 Enrol a customer on the sold-out show waitlist (Gap 5). */
    Map<String, Object> joinWaitlist(int userId, int showId);
    List<Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount);
    Map<String, Object> getBoxOfficeAnalytics(LocalDate fromDate, LocalDate toDate, Integer movieId, Integer theaterId);
    Map<String, Object> getDemandAndCancellationTrends(LocalDate fromDate, LocalDate toDate);
    byte[] exportBoxOfficeReport(String format, LocalDate fromDate, LocalDate toDate);
}
