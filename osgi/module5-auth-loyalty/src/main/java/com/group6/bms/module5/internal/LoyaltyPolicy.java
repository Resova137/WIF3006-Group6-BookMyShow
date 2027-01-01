package com.group6.bms.module5.internal;

import java.util.Map;

/** Loyalty rules, with the same defaults as bms.loyalty.* in Spring Boot. */
record LoyaltyPolicy(int pointsPerRinggit, int silverThreshold, int goldThreshold,
                     int pointsPerRinggitDiscount, int minRedeemPoints, int redeemBlockSize) {

    static final LoyaltyPolicy DEFAULT = new LoyaltyPolicy(1, 500, 2000, 100, 100, 100);

    LoyaltyPolicy {
        if (pointsPerRinggit < 1 || pointsPerRinggitDiscount < 1 || minRedeemPoints < 1 || redeemBlockSize < 1) {
            throw new IllegalArgumentException("loyalty rates and redemption sizes must be at least 1");
        }
        if (silverThreshold < 1 || goldThreshold <= silverThreshold) {
            throw new IllegalArgumentException("tier thresholds must satisfy 0 < silver < gold");
        }
    }

    /** Applies ConfigAdmin values on top of this policy; throws IllegalArgumentException if the result is not valid. */
    LoyaltyPolicy with(Map<String, Object> p) {
        return new LoyaltyPolicy(
                number(p, "pointsPerRinggit", pointsPerRinggit),
                number(p, "silverThreshold", silverThreshold),
                number(p, "goldThreshold", goldThreshold),
                number(p, "pointsPerRinggitDiscount", pointsPerRinggitDiscount),
                number(p, "minRedeemPoints", minRedeemPoints),
                number(p, "redeemBlockSize", redeemBlockSize));
    }

    Tier tierFor(int lifetimePoints) {
        if (lifetimePoints >= goldThreshold) {
            return Tier.GOLD;
        }
        return lifetimePoints >= silverThreshold ? Tier.SILVER : Tier.BRONZE;
    }

    int thresholdOf(Tier tier) {
        return switch (tier) {
            case BRONZE -> 0;
            case SILVER -> silverThreshold;
            case GOLD -> goldThreshold;
        };
    }

    private static int number(Map<String, Object> p, String key, int fallback) {
        Object value = p.get(key);
        return value == null ? fallback : Integer.parseInt(value.toString().trim());
    }
}
