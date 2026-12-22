package com.example.bookmyshow.module1.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReviewRequest(
        @NotNull(message = "is required") Integer userId,
        @NotNull(message = "is required") Integer movieId,
        @NotNull(message = "is required") Integer score,
        @Size(max = 500, message = "must be 500 characters or fewer") String comment) {
}
