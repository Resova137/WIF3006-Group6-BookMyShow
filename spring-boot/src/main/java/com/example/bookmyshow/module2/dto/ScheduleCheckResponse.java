// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * M2.1 Result of a showtime clash check, including the clashing show when there is one.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleCheckResponse {

    private boolean conflict;

    private int theaterId;
    private String theaterName;
    private String movieName;

    private LocalDateTime requestedStart;
    private LocalDateTime requestedEnd;
    /** End of the show plus the cleaning gap: the earliest time the next show may start. */
    private LocalDateTime hallFreeAt;

    private int durationMinutes;
    private int bufferMinutes;

    private Integer conflictingShowId;
    private String conflictingMovieName;
    private LocalDateTime conflictingStart;
    private LocalDateTime conflictingEnd;

    private String message;
}
