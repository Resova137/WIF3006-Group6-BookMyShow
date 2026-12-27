package com.group6.bms.module5.internal;

/** Loyalty membership tiers, lowest first. */
enum Tier {
    BRONZE,
    SILVER,
    GOLD;

    /** The next tier up, or null for GOLD. */
    Tier next() {
        return this == GOLD ? null : values()[ordinal() + 1];
    }
}
