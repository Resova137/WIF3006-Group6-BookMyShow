// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** M2.4 Cinema moves a show. Example JSON: {"newStartTime":"2027-01-06T15:00:00","reason":"Hall maintenance"} */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowRescheduleRequest {

    @NotNull(message = "newStartTime is required")
    private LocalDateTime newStartTime;

    /** Optional cleaning gap in minutes; defaults to bms.hall.default-buffer-minutes. */
    private Integer bufferMinutes;

    private String reason;

    /** Optional staff user ID, checked against Module 5 roles when Module 5 is available. */
    private Integer requestedByUserId;
}
