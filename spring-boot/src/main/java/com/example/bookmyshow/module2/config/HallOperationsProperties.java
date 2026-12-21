package com.example.bookmyshow.module2.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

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
}
