package com.example.bookmyshow.module4.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CancelBookingRequest {
    private String reason;

    /**
     * Optional flag (Gap 4): false (default) applies customer tiered refund (80%/50%/0%);
     * true applies 100% full refund for cinema-initiated show cancellations.
     */
    @Builder.Default
    private boolean cinemaInitiated = false;

    /** Backward-compatible 1-argument constructor (cinemaInitiated defaults to false). */
    public CancelBookingRequest(String reason) {
        this.reason = reason;
        this.cinemaInitiated = false;
    }
}
