package com.example.bookmyshow.module1.enums;

/** M1.5 outcome. GUARDIAN_REQUIRED still counts as eligible, so Module 4 lets the booking continue. */
public enum AgeDecision {
    ALLOWED,
    GUARDIAN_REQUIRED,
    BLOCKED
}
