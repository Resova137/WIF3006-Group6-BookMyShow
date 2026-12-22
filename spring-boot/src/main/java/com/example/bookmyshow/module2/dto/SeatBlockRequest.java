// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * M2.2 Block or unblock seats for a show.
 * Example JSON: {"seatNos":["1A","1B"],"reason":"MAINTENANCE","note":"Broken recliner","blocked":true}
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatBlockRequest {

    @NotEmpty(message = "seatNos must list at least one seat")
    private List<String> seatNos;

    /** MAINTENANCE or VIP (required when blocking, ignored when unblocking). */
    private String reason;

    /** Optional free-text note, e.g. "Broken recliner". */
    private String note;

    /** true = block the seats, false = unblock them. */
    @Builder.Default
    private boolean blocked = true;

    /** Optional staff user ID, checked against Module 5 roles when Module 5 is available. */
    private Integer requestedByUserId;
}
