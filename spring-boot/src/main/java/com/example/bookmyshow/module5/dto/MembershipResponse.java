package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.MembershipTier;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Membership tier status plus the rules used to calculate it (M5.3). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipResponse {
    private Integer userId;
    private MembershipTier tier;
    private int lifetimePoints;
    /** Null when already GOLD. */
    private MembershipTier nextTier;
    private int pointsToNextTier;
    private MembershipPolicyResponse policy;
}
