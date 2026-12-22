package com.example.bookmyshow.module5.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Read-only view of the configured loyalty rules, so the UI and report show the real values in use. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipPolicyResponse {
    private int pointsPerRinggit;
    private int silverThreshold;
    private int goldThreshold;
    private int pointsPerRinggitDiscount;
    private int minRedeemPoints;
    private int redeemBlockSize;
}
