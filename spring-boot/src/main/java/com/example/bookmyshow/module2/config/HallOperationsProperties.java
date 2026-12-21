package com.example.bookmyshow.module2.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.LocalTime;

/**
 * Externalised Module 2 hall operations configuration.
 * Bound from application.properties using prefix "bms.hall".
 * Owner: Elysia Yung Shi Xi (23004935).
 */
@Data
@ConfigurationProperties(prefix = "bms.hall")
public class HallOperationsProperties {

    /** M2.1 Default cleaning gap (minutes) required between two shows in the same hall. */
    private int defaultBufferMinutes = 20;

    /** M2.1 Largest cleaning gap (minutes) staff may request for one show. */
    private int maxBufferMinutes = 120;

    /** M2.1 Earliest time of day a show may start. */
    private LocalTime openingTime = LocalTime.of(9, 0);

    /** M2.1 Latest time of day a show may start. */
    private LocalTime lastShowStart = LocalTime.of(23, 30);

    /** M2.5 Hour the hall closes (24 = midnight); opening hours run from openingTime to this hour. */
    private int closingHour = 24;

    // ----- M2.3 Dynamic pricing rules (applied on top of each seat's base price) -----

    /** Turn dynamic pricing on or off; when off, every seat costs its base price. */
    private boolean dynamicPricingEnabled = true;

    /** Extra charge for shows on Saturday or Sunday, in percent. */
    private int weekendSurchargePercent = 20;

    /** Extra charge for shows starting in peak hours, in percent. */
    private int peakSurchargePercent = 15;

    /** Peak hours start at this hour (inclusive), 24-hour clock. */
    private int peakStartHour = 18;

    /** Peak hours end at this hour (exclusive): 23 means shows starting up to 22:59. */
    private int peakEndHour = 23;

    /** Booking at least this many days before the show date counts as early bird. */
    private int earlyBirdDaysAhead = 3;

    /** Early-bird discount, in percent. */
    private int earlyBirdDiscountPercent = 10;

    /** The final price never drops below this percent of the base price. */
    private int minPricePercent = 70;

    /** The final price never rises above this percent of the base price. */
    private int maxPricePercent = 150;

    /** Final prices are rounded to the nearest multiple of this amount (RM). */
    private BigDecimal roundTo = new BigDecimal("0.50");
}
