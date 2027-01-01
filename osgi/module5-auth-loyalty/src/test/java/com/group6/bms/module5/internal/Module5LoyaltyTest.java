package com.group6.bms.module5.internal;

import com.group6.bms.module5.internal.LoyaltyService.Accrual;
import com.group6.bms.module5.internal.LoyaltyService.Membership;
import com.group6.bms.module5.internal.LoyaltyService.Redemption;
import com.group6.bms.module5.internal.LoyaltyService.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** M5.3 accrual and tiers, M5.4 redemption. */
class Module5LoyaltyTest extends Module5TestSupport {

    private int user;
    private String token;

    @BeforeEach
    void registerCustomer() {
        user = newCustomer("aina");
        token = loginAs("aina");
    }

    private Membership membership() {
        return ops.membership(token, null);
    }

    @Test
    void newMemberIsBronze() {
        assertEquals(new Membership(user, 0, 0, Tier.BRONZE, Tier.SILVER, 500, new BigDecimal("0.00")), membership());
    }

    @Test
    void onePointPerWholeRinggitPaid() {
        String reference = addBooking(user, "27.90", "CONFIRMED");

        Map<String, Object> result = shared.accrueLoyaltyPoints(user, new BigDecimal("27.90"));

        assertEquals(27, result.get("pointsEarned"));
        assertEquals(reference, result.get("bookingReference"));
        assertEquals(27, result.get("pointsBalance"));
        assertEquals(false, result.get("tierUpgraded"));
    }

    @Test
    void eachBookingEarnsOnlyOnce() {
        String staff = newUserWithRole("staff", Role.CINEMA_STAFF);
        String reference = addBooking(user, "50.00", "CONFIRMED");
        shared.accrueLoyaltyPoints(user, new BigDecimal("50.00"));

        assertRefused("NO_ELIGIBLE_BOOKING", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("50.00")));
        assertRefused("POINTS_ALREADY_ACCRUED", () -> ops.accrue(staff, user, reference.toLowerCase()));
        assertEquals(50, membership().pointsBalance());

        // A second booking with the same price does earn
        addBooking(user, "50.00", "CONFIRMED");
        shared.accrueLoyaltyPoints(user, new BigDecimal("50.00"));
        assertEquals(100, membership().pointsBalance());
    }

    @Test
    void onlyTheCustomersOwnConfirmedBookingsEarn() {
        String staff = newUserWithRole("staff", Role.CINEMA_STAFF);
        int other = newCustomer("other");
        String cancelled = addBooking(user, "30.00", "CANCELLED");
        String othersBooking = addBooking(other, "40.00", "CONFIRMED");

        assertRefused("NO_ELIGIBLE_BOOKING", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("30.00")));
        assertRefused("NO_ELIGIBLE_BOOKING", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("40.00")));
        assertRefused("BOOKING_NOT_CONFIRMED", () -> ops.accrue(staff, user, cancelled));
        assertRefused("BOOKING_USER_MISMATCH", () -> ops.accrue(staff, user, othersBooking));
        assertRefused("BOOKING_NOT_FOUND", () -> ops.accrue(staff, user, "BMS-NONE"));
        assertRefused("INVALID_AMOUNT", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("-1")));
        assertRefused("USER_NOT_FOUND", () -> shared.accrueLoyaltyPoints(999, new BigDecimal("40.00")));
        assertEquals(0, membership().pointsBalance());
    }

    @Test
    void noPointsAreGivenWhileModule4IsMissing() {
        addBooking(user, "30.00", "CONFIRMED");
        ops.unbindBookingService(module4);
        assertRefused("BOOKING_VERIFICATION_UNAVAILABLE", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("30.00")));
        ops.bindBookingService(module4);
        shared.accrueLoyaltyPoints(user, new BigDecimal("30.00"));
        assertEquals(30, membership().pointsBalance());
    }

    @Test
    void tiersUpgradeExactlyAtTheThresholds() {
        earn(user, 499);
        assertEquals(Tier.BRONZE, membership().tier());
        assertEquals(1, membership().pointsToNextTier());
        earn(user, 1);
        assertEquals(Tier.SILVER, membership().tier());
        earn(user, 1499);
        assertEquals(Tier.SILVER, membership().tier());
        addBooking(user, "1.00", "CONFIRMED");
        Map<String, Object> gold = shared.accrueLoyaltyPoints(user, BigDecimal.ONE);
        assertEquals("GOLD", gold.get("tier"));
        assertEquals("SILVER", gold.get("previousTier"));
        assertEquals(true, gold.get("tierUpgraded"));
        assertNull(membership().nextTier());
    }

    @Test
    void redeemingNeverLowersTheTier() {
        earn(user, 2000);
        assertEquals(0, new BigDecimal("20.00").compareTo(shared.redeemPointsForDiscount(user, 2000)));
        Membership m = membership();
        assertEquals(0, m.pointsBalance());
        assertEquals(2000, m.lifetimePoints());
        assertEquals(Tier.GOLD, m.tier());
    }

    @Test
    void raisedThresholdsDoNotLowerAnExistingTierAndBadSettingsAreIgnored() {
        earn(user, 500);
        ops.modified(Map.of("silverThreshold", "1000", "goldThreshold", 5000));
        earn(user, 10);
        assertEquals(Tier.SILVER, membership().tier());

        ops.modified(Map.of("silverThreshold", "9000"));
        ops.modified(Map.of("pointsPerRinggit", "abc"));
        assertEquals(1000, ops.policy().silverThreshold(), "invalid settings must leave the last valid rules in place");
    }

    @Test
    void redemptionTakesPointsAndGivesOneRinggitPerHundred() {
        earn(user, 350);
        Redemption r = ops.redeem(token, 300, "request-0001");
        assertEquals(new BigDecimal("3.00"), r.discountAmount());
        assertEquals(50, r.remainingBalance());
        assertEquals(50, membership().pointsBalance());
    }

    @Test
    void insufficientBalanceDeductsNothing() {
        earn(user, 150);
        assertRefused("INSUFFICIENT_POINTS", () -> shared.redeemPointsForDiscount(user, 200));
        assertEquals(150, membership().pointsBalance());
        assertEquals(1, ops.history(token, null).size());
    }

    @Test
    void redemptionAmountMustBeAMultipleOfOneHundred() {
        earn(user, 1000);
        for (int points : new int[]{-100, 0, 50, 99, 150}) {
            assertRefused("INVALID_REDEMPTION_POINTS", () -> shared.redeemPointsForDiscount(user, points));
        }
        assertEquals(1000, membership().pointsBalance());
    }

    @Test
    void repeatedRequestIdIsRefused() {
        earn(user, 500);
        ops.redeem(token, 100, "request-0001");
        assertRefused("DUPLICATE_REDEMPTION", () -> ops.redeem(token, 100, "request-0001"));
        assertRefused("INVALID_REQUEST_ID", () -> ops.redeem(token, 100, "short"));
        assertRefused("INSUFFICIENT_POINTS", () -> ops.redeem(token, 1000, "request-0002"));
        assertEquals(400, membership().pointsBalance());
    }

    @Test
    void deactivatedAccountCannotEarnOrRedeem() {
        earn(user, 200);
        addBooking(user, "25.00", "CONFIRMED");
        ops.setActive(adminToken(), user, false, "Fraud check");
        assertRefused("ACCOUNT_DEACTIVATED", () -> shared.accrueLoyaltyPoints(user, new BigDecimal("25.00")));
        assertRefused("ACCOUNT_DEACTIVATED", () -> shared.redeemPointsForDiscount(user, 100));
        assertEquals(200, ops.membership(adminToken(), user).pointsBalance());
    }

    @Test
    void failedCheckoutRedemptionIsReturnedExactlyOnce() {
        earn(user, 500);
        assertEquals(new BigDecimal("2.00"), shared.redeemForCheckout(user, 200, "HOLD-AAAA", "HOLD-AAAA-1"));
        assertEquals(300, membership().pointsBalance());

        assertTrue(shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1"));
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1"), "a second undo must not give more points");
        assertRefused("REDEMPTION_NOT_PENDING", () -> shared.confirmCheckoutRedemption("HOLD-AAAA-1"));
        assertEquals(500, membership().pointsBalance());
        assertEquals(500, membership().lifetimePoints(), "returned points are not newly earned");
        assertEquals(List.of("REVERSAL", "REDEEM", "EARN"), ops.history(token, null).stream().map(Transaction::type).toList());
    }

    @Test
    void reversalOnlyTouchesTheNamedAttempt() {
        earn(user, 1000);
        // Same user and same points every time, so only the reference tells them apart
        shared.redeemForCheckout(user, 200, "HOLD-AAAA", "HOLD-AAAA-1");
        shared.confirmCheckoutRedemption("HOLD-AAAA-1");
        shared.confirmCheckoutRedemption("HOLD-AAAA-1"); // repeating is harmless
        shared.redeemForCheckout(user, 200, "HOLD-BBBB", "HOLD-BBBB-1");
        shared.redeemForCheckout(user, 200, "HOLD-CCCC", "HOLD-CCCC-1");
        shared.redeemPointsForDiscount(user, 200);
        assertEquals(200, membership().pointsBalance());

        assertTrue(shared.reverseCheckoutRedemption(user, "HOLD-BBBB-1"));
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-BBBB-1"));
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1"), "a confirmed redemption is final");
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-ZZZZ-1"), "unknown attempt");
        assertEquals(400, membership().pointsBalance());
        assertEquals("REV-HOLD-BBBB-1", ops.history(token, null).get(0).reference());
        assertEquals(List.of("HOLD-CCCC-1"), pending());
    }

    @Test
    void reversalByAnotherUserChangesNothing() {
        int other = newCustomer("other");
        earn(user, 300);
        earn(other, 300);
        shared.redeemForCheckout(user, 200, "HOLD-AAAA", "HOLD-AAAA-1");

        assertFalse(shared.reverseCheckoutRedemption(other, "HOLD-AAAA-1"));
        assertEquals(300, ops.membership(adminToken(), other).pointsBalance());
        assertEquals(100, membership().pointsBalance());
        assertTrue(shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1"), "the owner can still get the points back");
    }

    @Test
    void checkoutReferenceWorksOnceAndMustBeValid() {
        earn(user, 500);
        shared.redeemForCheckout(user, 100, "HOLD-AAAA", "HOLD-AAAA-1");
        assertRefused("DUPLICATE_REDEMPTION", () -> shared.redeemForCheckout(user, 100, "HOLD-AAAA", "HOLD-AAAA-1"));
        assertRefused("INVALID_REQUEST_ID", () -> shared.redeemForCheckout(user, 100, "HOLD-AAAA", null));
        assertRefused("INSUFFICIENT_POINTS", () -> shared.redeemForCheckout(user, 900, "HOLD-BBBB", "HOLD-BBBB-1"));
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-BBBB-1"), "nothing was taken, so nothing comes back");
        assertEquals(400, membership().pointsBalance());
    }

    @Test
    void concurrentReversalsReturnThePointsOnce() throws Exception {
        earn(user, 300);
        shared.redeemForCheckout(user, 300, "HOLD-AAAA", "HOLD-AAAA-1");
        List<Object> results = runTogether(Collections.nCopies(8, () -> shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1")));
        assertEquals(1, results.stream().filter(Boolean.TRUE::equals).count(), results.toString());
        assertEquals(7, results.stream().filter(Boolean.FALSE::equals).count(), results.toString());
        assertEquals(300, membership().pointsBalance());
    }

    @Test
    void confirmAndReverseAtTheSameTimeNeverBothWin() throws Exception {
        earn(user, 1000);
        for (int i = 0; i < 10; i++) {
            String reference = "HOLD-RACE-" + i;
            int before = membership().pointsBalance();
            shared.redeemForCheckout(user, 100, "HOLD-RACE", reference);
            List<Object> results = runTogether(List.of(
                    () -> { shared.confirmCheckoutRedemption(reference); return "confirmed"; },
                    () -> shared.reverseCheckoutRedemption(user, reference)));
            boolean confirmed = "confirmed".equals(results.get(0));
            assertEquals(!confirmed, results.get(1), results.toString());
            assertEquals(confirmed ? before - 100 : before, membership().pointsBalance());
        }
    }

    @Test
    void unfinishedRedemptionsAreSettledAgainstModule4sBookings() {
        earn(user, 1000);
        holds.addAll(List.of("HOLD-SAVED", "HOLD-FAILED", "HOLD-RETRY"));
        shared.redeemForCheckout(user, 100, "HOLD-SAVED", "HOLD-SAVED-1");
        addBookingWithPoints(user, "HOLD-SAVED", 100);
        shared.redeemForCheckout(user, 100, "HOLD-FAILED", "HOLD-FAILED-1");
        shared.redeemForCheckout(user, 100, "HOLD-RETRY", "HOLD-RETRY-1"); // failed first try of a hold that was then booked
        shared.redeemForCheckout(user, 100, "HOLD-RETRY", "HOLD-RETRY-2");
        addBookingWithPoints(user, "HOLD-RETRY", 100);
        shared.redeemForCheckout(user, 100, "HOLD-UNKNOWN", "HOLD-UNKNOWN-1"); // Module 4 restarted and forgot it
        assertEquals(500, membership().pointsBalance());

        ops.unbindBookingService(module4);
        ops.settlePendingRedemptions();
        assertEquals(5, pending().size(), "without Module 4 nothing can be decided");

        ops.bindBookingService(module4);
        ops.settlePendingRedemptions();
        ops.settlePendingRedemptions();
        assertEquals(List.of(), pending());
        assertEquals(800, membership().pointsBalance(), "FAILED, RETRY-1 and UNKNOWN come back; SAVED and RETRY-2 stay spent");
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-RETRY-2"));
    }

    @Test
    void redemptionSettledByModule4MeanwhileDoesNotStopTheOthers() {
        earn(user, 1000);
        holds.addAll(List.of("HOLD-AAAA", "HOLD-BBBB"));
        shared.redeemForCheckout(user, 100, "HOLD-AAAA", "HOLD-AAAA-1");
        shared.redeemForCheckout(user, 100, "HOLD-BBBB", "HOLD-BBBB-1");
        // While Module 5 waits, attempt 1 fails and is reversed, and attempt 2 on the same hold is booked
        onGetSeatHold = hold -> {
            if (hold.equals("HOLD-AAAA") && pending().contains("HOLD-AAAA-1")) {
                shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1");
                shared.redeemForCheckout(user, 100, hold, "HOLD-AAAA-2");
                shared.confirmCheckoutRedemption("HOLD-AAAA-2");
                addBookingWithPoints(user, hold, 100);
            }
        };

        ops.settlePendingRedemptions();

        assertEquals(List.of(), pending());
        assertEquals(900, membership().pointsBalance(), "only the booked attempt is spent");
    }

    private List<String> pending() {
        return ops.loyalty().pendingCheckoutRedemptions().stream().map(LoyaltyService.Pending::reference).toList();
    }

    @Test
    void historyListsEveryChangeNewestFirst() {
        String booking = addBooking(user, "250.00", "CONFIRMED");
        shared.accrueLoyaltyPoints(user, new BigDecimal("250.00"));
        ops.redeem(token, 100, "request-0001");

        List<Transaction> history = ops.history(token, null);

        assertEquals(2, history.size());
        Transaction redeem = history.get(0);
        assertEquals("REDEEM", redeem.type());
        assertEquals(100, redeem.points());
        assertEquals(150, redeem.balanceAfter());
        assertEquals(new BigDecimal("1.00"), redeem.discountAmount());
        Transaction earned = history.get(1);
        assertEquals("EARN", earned.type());
        assertEquals(250, earned.points());
        assertEquals(new BigDecimal("250.00"), earned.amountPaid());
        assertEquals(booking, earned.reference());
    }

    @Test
    void concurrentAccrualOfOneBookingEarnsOnce() throws Exception {
        addBooking(user, "80.00", "CONFIRMED");
        List<Object> results = runTogether(Collections.nCopies(8,
                () -> shared.accrueLoyaltyPoints(user, new BigDecimal("80.00"))));

        assertEquals(1, results.stream().filter(Map.class::isInstance).count(), results.toString());
        assertEquals(7, countRefused(results, "NO_ELIGIBLE_BOOKING"), results.toString());
        assertEquals(80, membership().pointsBalance());
    }

    @Test
    void concurrentRedemptionsNeverOverspend() throws Exception {
        earn(user, 350);
        List<Object> results = runTogether(Collections.nCopies(8, () -> shared.redeemPointsForDiscount(user, 100)));

        assertEquals(3, results.stream().filter(BigDecimal.class::isInstance).count(), results.toString());
        assertEquals(5, countRefused(results, "INSUFFICIENT_POINTS"), results.toString());
        assertEquals(50, membership().pointsBalance());
    }

    @Test
    void mixedConcurrentChangesKeepBalanceAndLedgerInStep() throws Exception {
        earn(user, 1000);
        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            addBooking(user, "60.00", "CONFIRMED");
            tasks.add(() -> shared.accrueLoyaltyPoints(user, new BigDecimal("60.00")));
            tasks.add(() -> shared.redeemPointsForDiscount(user, 100));
        }
        List<Object> results = runTogether(tasks);

        assertTrue(results.stream().noneMatch(RuntimeException.class::isInstance), results.toString());
        assertEquals(1000 + 5 * 60 - 5 * 100, membership().pointsBalance());
        int ledger = ops.history(token, null).stream().mapToInt(t -> t.type().equals("REDEEM") ? -t.points() : t.points()).sum();
        assertEquals(membership().pointsBalance(), ledger);
        assertEquals(1300, membership().lifetimePoints());
    }

    @Test
    void staffAccrualResultShowsTheUpgrade() {
        String staff = newUserWithRole("staff", Role.CINEMA_STAFF);
        Accrual a = ops.accrue(staff, user, addBooking(user, "512.40", "CONFIRMED"));
        assertEquals(512, a.pointsEarned());
        assertTrue(a.tierUpgraded());
        assertEquals("POINTS_ACCRUED", ops.auditLog(adminToken(), user).get(0).action());
    }
}
