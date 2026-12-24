// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * M2.3 Dynamic price for one seat, with every rule that was applied, so customers and staff can see why.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PriceQuoteResponse {

    private int showId;
    private String seatNo;
    private String seatType;

    private LocalDateTime showStart;
    private LocalDateTime bookingTime;

    private BigDecimal basePrice;
    private BigDecimal finalPrice;

    /** Each rule applied, e.g. "Weekend show +20%". Empty when the base price applies. */
    private List<String> appliedRules;

    /** True when the price hit the minimum or maximum limit. */
    private boolean limitApplied;

    private boolean dynamicPricingEnabled;
}
