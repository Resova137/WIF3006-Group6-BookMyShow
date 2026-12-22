// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * M2.1 One show in a hall's schedule (returned after scheduling and by the schedule listing).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduledShowResponse {

    private int showId;

    private int theaterId;
    private String theaterName;

    private int movieId;
    private String movieName;

    private LocalDateTime startTime;
    private LocalDateTime endTime;
    /** End of the show plus the cleaning gap. */
    private LocalDateTime hallFreeAt;

    private int durationMinutes;
    private int bufferMinutes;
    private int seatCount;
    /** M2.4 SCHEDULED, RESCHEDULED or CANCELLED. */
    private String status;

    private String message;
}
