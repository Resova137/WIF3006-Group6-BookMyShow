package com.example.bookmyshow.module5.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Loyalty rules (M5.3 and M5.4), bound from {@code bms.loyalty.*}. The defaults below are the group's
 * documented baseline; no thresholds were predefined elsewhere in the project, so every value is configurable.
 */
@Data
@ConfigurationProperties(prefix = "bms.loyalty")
public class LoyaltyPolicyProperties {

    /** Points earned per whole RM1 actually paid (rounded down). */
    private int pointsPerRinggit = 1;

    /** Lifetime points needed to reach SILVER. */
    private int silverThreshold = 500;

    /** Lifetime points needed to reach GOLD. */
    private int goldThreshold = 2000;

    /** Points that make up a RM1.00 discount. */
    private int pointsPerRinggitDiscount = 100;

    /** Smallest redemption allowed. */
    private int minRedeemPoints = 100;

    /** Redemptions must be a multiple of this many points. */
    private int redeemBlockSize = 100;

    /** Fails start-up when the configured rules are inconsistent. */
    public void validate() {
        if (pointsPerRinggit < 1 || pointsPerRinggitDiscount < 1 || minRedeemPoints < 1 || redeemBlockSize < 1) {
            throw new IllegalStateException("bms.loyalty.* rates and redemption sizes must all be at least 1.");
        }
        if (silverThreshold < 1 || goldThreshold <= silverThreshold) {
            throw new IllegalStateException("bms.loyalty thresholds must satisfy 0 < silver-threshold < gold-threshold.");
        }
    }
}
