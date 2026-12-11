package com.example.bookmyshow.module4.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled background job that automatically releases expired Module 4 seat holds.
 */
@Component
public class SeatHoldExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(SeatHoldExpiryScheduler.class);
    private final BookingLifecycleService bookingLifecycleService;

    public SeatHoldExpiryScheduler(BookingLifecycleService bookingLifecycleService) {
        this.bookingLifecycleService = bookingLifecycleService;
    }

    @Scheduled(fixedDelayString = "${bms.booking.hold-cleanup-interval-ms:15000}")
    public void sweepExpiredHolds() {
        int expiredCount = bookingLifecycleService.expireStaleHolds();
        if (expiredCount > 0) {
            log.info("Expired {} stale seat hold(s) and restored seats to AVAILABLE.", expiredCount);
        }
    }
}
