package com.example.bookmyshow.module5.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RedemptionRequest {

    @NotNull(message = "points is required")
    @Positive(message = "points must be greater than 0")
    private Integer points;

    /** Client-generated idempotency key: retrying with the same requestId never deducts points twice. */
    @NotBlank(message = "requestId is required")
    @Pattern(regexp = "^[A-Za-z0-9-]{8,64}$", message = "requestId must be 8 to 64 letters, digits or hyphens")
    private String requestId;
}
