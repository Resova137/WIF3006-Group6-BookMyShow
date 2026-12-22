// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** M2.4 Cinema cancels a show. Example JSON: {"reason":"Projector failure"} */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowCancelRequest {

    @NotBlank(message = "reason is required")
    private String reason;

    /** Optional staff user ID, checked against Module 5 roles when Module 5 is available. */
    private Integer requestedByUserId;
}
