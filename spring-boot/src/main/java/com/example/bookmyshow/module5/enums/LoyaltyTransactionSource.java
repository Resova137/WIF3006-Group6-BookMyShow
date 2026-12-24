package com.example.bookmyshow.module5.enums;

/** Where a loyalty transaction originated, kept for auditing. */
public enum LoyaltyTransactionSource {
    /** Post-commit accrual or in-checkout redemption requested by Module 4. */
    MODULE4_CHECKOUT,
    /** Accrual recorded by cinema staff against a confirmed booking reference. */
    STAFF_MANUAL,
    /** Redemption requested directly by the customer through the Module 5 API. */
    CUSTOMER_REQUEST
}
