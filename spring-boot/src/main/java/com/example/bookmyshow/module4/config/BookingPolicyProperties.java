package com.example.bookmyshow.module4.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalised Module 4 booking lifecycle policy configuration.
 * Bound from application.properties using prefix "bms.booking".
 */
@Data
@ConfigurationProperties(prefix = "bms.booking")
public class BookingPolicyProperties {

    /** Duration in seconds before an unconfirmed seat hold expires automatically. */
    private long holdTtlSeconds = 300;

    /** Fixed delay in milliseconds between background hold-expiry sweep runs. */
    private long holdCleanupIntervalMs = 15000;

    /** Hours before showtime qualifying for the highest refund tier (default >= 24h -> 80%). */
    private long tierHighHours = 24;
    private int tierHighRefundPercent = 80;

    /** Hours before showtime qualifying for the middle refund tier (default 2h–24h -> 50%). */
    private long tierMidHours = 2;
    private int tierMidRefundPercent = 50;

    /** Refund percentage when cancelling less than tierMidHours before showtime (default 0%). */
    private int tierLowRefundPercent = 0;
}
