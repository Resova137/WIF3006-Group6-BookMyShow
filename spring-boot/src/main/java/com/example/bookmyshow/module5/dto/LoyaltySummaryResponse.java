package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.MembershipTier;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** Balance and membership view (M5.3 and M5.4). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltySummaryResponse {
    private Integer userId;
    private int pointsBalance;
    private int lifetimePoints;
    private MembershipTier tier;
    /** Null when already GOLD. */
    private MembershipTier nextTier;
    private int pointsToNextTier;
    /** Ringgit value of the current balance at the configured redemption rate. */
    private BigDecimal redeemableValue;
}
