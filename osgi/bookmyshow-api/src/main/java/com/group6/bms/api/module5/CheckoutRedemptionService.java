package com.group6.bms.api.module5;

import java.math.BigDecimal;

/**
 * Optional companion of {@link AuthLoyaltyService}, needed only in the OSGi version.
 *
 * In Spring Boot, redeemPointsForDiscount joins Module 4's checkout transaction, so a failed checkout rolls the
 * deduction back. OSGi bundles own separate databases and share no transaction, so Module 4 redeems in steps:
 *   1. redeemForCheckout takes the points and marks them PENDING under a reference that is unique to this attempt
 *   2. confirmCheckoutRedemption after the booking is saved, or reverseCheckoutRedemption if the checkout failed
 * If step 2 never arrives (Module 5 stopped, or the process was killed), Module 5 settles the PENDING redemption
 * against Module 4's bookings the next time both are running.
 *
 * It is a separate interface so that AuthLoyaltyService stays identical in both frameworks and existing
 * implementations and test stubs keep compiling. A provider registers one object for both interfaces.
 *
 * Owner: Sanchay A/L Ravindran (24004588).
 */
public interface CheckoutRedemptionService {

    /**
     * Same rules and result as redeemPointsForDiscount.
     *
     * @param holdToken         the seat hold being checked out
     * @param checkoutReference unique for every checkout attempt (8 to 64 letters, digits or hyphens)
     */
    BigDecimal redeemForCheckout(int userId, int points, String holdToken, String checkoutReference);

    /** The booking was saved, so the points are spent and can no longer be reversed. Safe to repeat. */
    void confirmCheckoutRedemption(String checkoutReference);

    /**
     * The checkout failed: gives back the points of exactly this attempt, once.
     * This is not a refund for cancelled bookings (Gap 6 boundary).
     *
     * @return false, changing nothing, if this user has no PENDING redemption with this reference
     */
    boolean reverseCheckoutRedemption(int userId, String checkoutReference);
}
