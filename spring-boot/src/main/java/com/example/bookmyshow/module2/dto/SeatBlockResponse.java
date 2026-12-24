// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** M2.2 Result of blocking or unblocking seats. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatBlockResponse {

    private int showId;
    /** BLOCKED or UNBLOCKED. */
    private String action;
    /** MAINTENANCE or VIP when blocking; null when unblocking. */
    private String reason;
    private List<String> seatNos;
    /** How many seats of this show are blocked after the change. */
    private int totalBlockedSeats;
    private String message;
}
