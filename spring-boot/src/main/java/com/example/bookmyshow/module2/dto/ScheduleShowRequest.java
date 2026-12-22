// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * M2.1 Request to check or schedule a showtime in a hall.
 * Example JSON: {"theaterId":1,"movieId":1,"startTime":"2027-01-05T14:00:00","classicPrice":18,"premiumPrice":28}
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleShowRequest {

    @NotNull(message = "theaterId is required")
    private Integer theaterId;

    @NotNull(message = "movieId is required")
    private Integer movieId;

    /** Proposed start date and time, e.g. 2027-01-05T14:00:00. */
    @NotNull(message = "startTime is required")
    private LocalDateTime startTime;

    /** Optional cleaning gap in minutes; defaults to bms.hall.default-buffer-minutes. */
    private Integer bufferMinutes;

    /** Base price for CLASSIC seats (required when scheduling, ignored by the check endpoint). */
    private Integer classicPrice;

    /** Base price for PREMIUM seats (required when scheduling, ignored by the check endpoint). */
    private Integer premiumPrice;

    /** Optional show to ignore during the clash check (used when rescheduling a show in M2.4). */
    private Integer excludeShowId;

    /** Optional staff user ID, checked against Module 5 roles when Module 5 is available. */
    private Integer requestedByUserId;
}
