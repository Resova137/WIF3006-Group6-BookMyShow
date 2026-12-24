package com.example.bookmyshow.module5.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Staff accrual against an existing Module 4 booking. The amount is never supplied by the caller:
 * it is read from the confirmed booking so points cannot be invented.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AccrualRequest {

    @NotNull(message = "userId is required")
    @Positive(message = "userId must be positive")
    private Integer userId;

    @NotBlank(message = "bookingReference is required")
    @Size(max = 40, message = "bookingReference must be at most 40 characters")
    private String bookingReference;
}
