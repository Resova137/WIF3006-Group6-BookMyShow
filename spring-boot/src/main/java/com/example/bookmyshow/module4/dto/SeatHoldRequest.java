package com.example.bookmyshow.module4.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatHoldRequest {

    @NotNull(message = "userId is required")
    private Integer userId;

    @NotNull(message = "showId is required")
    private Integer showId;

    @NotEmpty(message = "At least one seat number must be requested")
    private List<String> seatNumbers;

    /** Optional override TTL in seconds for testing or demo (bounded 1–1800s). */
    private Long ttlSecondsOverride;
}
