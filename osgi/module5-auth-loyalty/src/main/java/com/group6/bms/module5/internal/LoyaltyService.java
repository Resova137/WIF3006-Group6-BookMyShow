package com.group6.bms.module5.internal;

import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import com.group6.bms.module5.internal.AuditLog.Action;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static com.group6.bms.module5.internal.Module5Database.query;
import static com.group6.bms.module5.internal.Module5Database.update;

/**
 * M5.3 points accrual with tier upgrades and M5.4 redemption.
 * Every balance change locks the user's loyalty row first (SELECT ... FOR UPDATE), so changes for one user happen
 * one after another, and adds one ledger row whose unique reference stops the same event counting twice.
 * Points are not taken back when a booking is cancelled (Gap 6 boundary).
 */
final class LoyaltyService {

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");
    private static final String FROM_CHECKOUT = "MODULE4_CHECKOUT";
    private static final String FROM_STAFF = "STAFF_MANUAL";
    private static final String FROM_CUSTOMER = "CUSTOMER_REQUEST";

    record Membership(int userId, int pointsBalance, int lifetimePoints, Tier tier, Tier nextTier, int pointsToNextTier,
                      BigDecimal redeemableValue) {
    }

    record Accrual(int userId, String bookingReference, int pointsEarned, int pointsBalance, int lifetimePoints,
                   Tier previousTier, Tier tier) {
        boolean tierUpgraded() {
            return tier != previousTier;
        }
    }

    record Redemption(int userId, int pointsRedeemed, BigDecimal discountAmount, int remainingBalance, Tier tier,
                      String reference) {
    }

    record Transaction(long id, String type, String source, int points, BigDecimal amountPaid, BigDecimal discountAmount,
                       int balanceAfter, Tier tierAfter, String reference, LocalDateTime createdAt) {
    }

    private record Checkout(String reference, String holdToken) {
    }

    /** A checkout redemption Module 4 has neither confirmed nor reversed yet. */
    record Pending(String reference, int userId, String holdToken, boolean newestForHold) {
    }

    private record State(int balance, int lifetime, Tier tier) {
    }

    private final Module5Database db;
    /** Reads Module 4's bookings, or returns null when Module 4 is not running. */
    private final Supplier<List<CheckoutReceipt>> bookings;
    private final Clock clock;
    private volatile LoyaltyPolicy policy;

    LoyaltyService(Module5Database db, Supplier<List<CheckoutReceipt>> bookings, LoyaltyPolicy policy, Clock clock) {
        this.db = db;
        this.bookings = bookings;
        this.policy = policy;
        this.clock = clock;
    }

    LoyaltyPolicy policy() {
        return policy;
    }

    void setPolicy(LoyaltyPolicy policy) {
        this.policy = policy;
    }

    /** Every new account starts at BRONZE with no points. */
    static void openAccount(Connection conn, int userId, LocalDateTime now) throws SQLException {
        update(conn, "INSERT INTO m5_loyalty_accounts (user_id, points_balance, lifetime_points, tier, updated_at) "
                + "VALUES (?, 0, 0, 'BRONZE', ?)", userId, now);
    }

    // ---------------------------------------------------------------- M5.3 accrual

    /**
     * Called by Module 4 after a checkout has been saved. The shared contract does not pass the booking reference,
     * so the newest confirmed booking of this user with this total that has not earned points yet is used.
     */
    Accrual accrueForCheckout(int userId, BigDecimal amountPaid) {
        if (amountPaid == null || amountPaid.signum() < 0) {
            throw new Module5Exception("INVALID_AMOUNT", "amountPaid must be zero or greater.");
        }
        BigDecimal amount = amountPaid.setScale(2, RoundingMode.HALF_UP);
        List<String> candidates = readBookings().stream() // newest first
                .filter(b -> b.userId() == userId && "CONFIRMED".equals(b.status()) && b.totalPaid().compareTo(amount) == 0)
                .map(CheckoutReceipt::bookingReference)
                .toList();
        return db.transaction(conn -> {
            State state = lock(conn, userId);
            requireActive(conn, userId);
            for (String reference : candidates) {
                if (!referenceExists(conn, reference)) {
                    return accrue(conn, userId, state, reference, amount, FROM_CHECKOUT, null);
                }
            }
            throw new Module5Exception("NO_ELIGIBLE_BOOKING", "No confirmed booking without earned points matches user "
                    + userId + " and amount RM " + amount.toPlainString() + ".");
        });
    }

    /** Staff award points for one booking. The amount always comes from the booking, never from the caller. */
    Accrual accrueForBooking(int userId, String bookingReference, int actorUserId) {
        String reference = bookingReference == null ? "" : bookingReference.trim().toUpperCase(Locale.ROOT);
        CheckoutReceipt booking = readBookings().stream()
                .filter(b -> b.bookingReference().equals(reference)).findFirst()
                .orElseThrow(() -> new Module5Exception("BOOKING_NOT_FOUND", "Booking not found: " + reference));
        if (booking.userId() != userId) {
            throw new Module5Exception("BOOKING_USER_MISMATCH", "Booking " + reference + " does not belong to user " + userId + ".");
        }
        if (!"CONFIRMED".equals(booking.status())) {
            throw new Module5Exception("BOOKING_NOT_CONFIRMED",
                    "Only confirmed bookings earn points; booking " + reference + " is " + booking.status() + ".");
        }
        return db.transaction(conn -> {
            State state = lock(conn, userId);
            requireActive(conn, userId);
            if (referenceExists(conn, reference)) {
                throw new Module5Exception("POINTS_ALREADY_ACCRUED", "Points have already been given for booking " + reference + ".");
            }
            return accrue(conn, userId, state, reference, booking.totalPaid().setScale(2, RoundingMode.HALF_UP),
                    FROM_STAFF, actorUserId);
        });
    }

    private Accrual accrue(Connection conn, int userId, State before, String reference, BigDecimal amount,
                           String source, Integer actorUserId) throws SQLException {
        LoyaltyPolicy rules = policy;
        int points = amount.multiply(BigDecimal.valueOf(rules.pointsPerRinggit()))
                .setScale(0, RoundingMode.FLOOR).intValueExact();
        int lifetime = Math.addExact(before.lifetime(), points);
        Tier earned = rules.tierFor(lifetime);
        // Never lower the tier, even if the thresholds are raised later through ConfigAdmin
        Tier tier = earned.compareTo(before.tier()) > 0 ? earned : before.tier();
        State after = new State(Math.addExact(before.balance(), points), lifetime, tier);
        save(conn, userId, after);
        // A 0-point booking (fully discounted) is recorded too, so it is not matched again
        addTransaction(conn, userId, "EARN", source, points, amount, null, after, reference, actorUserId);
        AuditLog.record(conn, userId, actorUserId, Action.POINTS_ACCRUED, "+" + points + " points for booking " + reference
                + (tier != before.tier() ? "; tier upgraded " + before.tier() + " -> " + tier : ""), now());
        return new Accrual(userId, reference, points, after.balance(), lifetime, before.tier(), tier);
    }

    // ---------------------------------------------------------------- M5.4 redemption

    /** Shared contract call without a checkout reference: final at once, so it can never be reversed. */
    Redemption redeemForPeer(int userId, int points) {
        return redeem(userId, points, "RDM-" + UUID.randomUUID(), FROM_CHECKOUT, null, null);
    }

    /** Called by Module 4 during checkout, only after the payment details have passed. PENDING until it is settled. */
    Redemption redeemForCheckout(int userId, int points, String holdToken, String checkoutReference) {
        requireValidId(checkoutReference, "checkoutReference");
        requireValidId(holdToken, "holdToken");
        return redeem(userId, points, "RDM-" + checkoutReference, FROM_CHECKOUT, null, new Checkout(checkoutReference, holdToken));
    }

    /** The customer's request id makes a repeated request fail instead of taking the points twice. */
    Redemption redeemForCustomer(int userId, int points, String requestId) {
        String id = requestId == null ? "" : requestId.trim();
        requireValidId(id, "requestId");
        return redeem(userId, points, "REQ-" + userId + "-" + id, FROM_CUSTOMER, userId, null);
    }

    private static void requireValidId(String id, String name) {
        if (id == null || !REQUEST_ID.matcher(id).matches()) {
            throw new Module5Exception("INVALID_REQUEST_ID", name + " must be 8 to 64 letters, digits or hyphens.");
        }
    }

    /** @param checkout the Module 4 checkout that must confirm or reverse this redemption, or null if it is final */
    private Redemption redeem(int userId, int points, String reference, String source, Integer actorUserId, Checkout checkout) {
        LoyaltyPolicy rules = policy;
        if (points < rules.minRedeemPoints() || points % rules.redeemBlockSize() != 0) {
            throw new Module5Exception("INVALID_REDEMPTION_POINTS", "Points to redeem must be at least "
                    + rules.minRedeemPoints() + " and a multiple of " + rules.redeemBlockSize() + ".");
        }
        return db.transaction(conn -> {
            State before = lock(conn, userId);
            requireActive(conn, userId);
            if (referenceExists(conn, reference)) {
                throw new Module5Exception("DUPLICATE_REDEMPTION", "This redemption request has already been processed.");
            }
            if (before.balance() < points) {
                throw new Module5Exception("INSUFFICIENT_POINTS", "Insufficient loyalty points: balance " + before.balance()
                        + ", requested " + points + ".");
            }
            BigDecimal discount = discountFor(points, rules);
            State after = new State(before.balance() - points, before.lifetime(), before.tier());
            save(conn, userId, after);
            addTransaction(conn, userId, "REDEEM", source, points, null, discount, after, reference, actorUserId);
            if (checkout != null) {
                update(conn, "INSERT INTO m5_checkout_redemptions (reference, user_id, points, hold_token, status, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'PENDING', ?)", checkout.reference(), userId, points, checkout.holdToken(), now());
            }
            AuditLog.record(conn, userId, actorUserId, Action.POINTS_REDEEMED,
                    "-" + points + " points for RM " + discount.toPlainString() + " discount (" + source + ")", now());
            return new Redemption(userId, points, discount, after.balance(), after.tier(), reference);
        });
    }

    /** Module 4 saved the booking, so the points are spent. Repeating the call changes nothing. */
    void confirmCheckoutRedemption(String checkoutReference) {
        db.transaction(conn -> {
            if (settle(conn, checkoutReference, "CONFIRMED") == 0
                    && query(conn, "SELECT 1 FROM m5_checkout_redemptions WHERE reference = ? AND status = 'CONFIRMED'",
                    rs -> 1, checkoutReference).isEmpty()) {
                throw new Module5Exception("REDEMPTION_NOT_PENDING", "No pending redemption " + checkoutReference + ".");
            }
            return null;
        });
    }

    /**
     * Gives back the points of one failed checkout attempt. The step from PENDING to REVERSED can happen only once,
     * and only for the owner of the redemption. Allowed for a deactivated account: the points belong to the customer.
     */
    boolean reverseCheckoutRedemption(int userId, String checkoutReference) {
        return db.transaction(conn -> {
            State before = lock(conn, userId);
            List<Integer> owned = query(conn, "SELECT points FROM m5_checkout_redemptions WHERE reference = ? AND user_id = ?",
                    rs -> rs.getInt(1), checkoutReference, userId);
            if (owned.isEmpty() || settle(conn, checkoutReference, "REVERSED") == 0) {
                return false;
            }
            int points = owned.get(0);
            State after = new State(Math.addExact(before.balance(), points), before.lifetime(), before.tier());
            save(conn, userId, after);
            addTransaction(conn, userId, "REVERSAL", FROM_CHECKOUT, points, null, null, after, "REV-" + checkoutReference, null);
            AuditLog.record(conn, userId, null, Action.REDEMPTION_REVERSED,
                    "+" + points + " points returned: checkout failed after redemption", now());
            return true;
        });
    }

    /** Changes a PENDING redemption; returns 0 if it was already settled. */
    private int settle(Connection conn, String checkoutReference, String status) throws SQLException {
        return update(conn, "UPDATE m5_checkout_redemptions SET status = ?, updated_at = ? WHERE reference = ? AND status = 'PENDING'",
                status, now(), checkoutReference);
    }

    List<Pending> pendingCheckoutRedemptions() {
        return db.transaction(conn -> query(conn, """
                SELECT p.reference, p.user_id, p.hold_token,
                       NOT EXISTS (SELECT 1 FROM m5_checkout_redemptions n WHERE n.hold_token = p.hold_token AND n.id > p.id) AS newest
                FROM m5_checkout_redemptions p WHERE p.status = 'PENDING' ORDER BY p.id""",
                rs -> new Pending(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getBoolean(4))));
    }

    // ---------------------------------------------------------------- queries

    Membership membership(int userId) {
        LoyaltyPolicy rules = policy;
        return db.transaction(conn -> {
            AccountService.find(conn, userId);
            State s = read(conn, userId, "");
            Tier next = s.tier().next();
            int missing = next == null ? 0 : Math.max(0, rules.thresholdOf(next) - s.lifetime());
            return new Membership(userId, s.balance(), s.lifetime(), s.tier(), next, missing, discountFor(s.balance(), rules));
        });
    }

    /** Newest first. */
    List<Transaction> history(int userId) {
        return db.transaction(conn -> {
            AccountService.find(conn, userId);
            return query(conn, "SELECT * FROM m5_loyalty_transactions WHERE user_id = ? ORDER BY id DESC",
                    rs -> new Transaction(rs.getLong("id"), rs.getString("type"), rs.getString("source"), rs.getInt("points"),
                            rs.getBigDecimal("amount_paid"), rs.getBigDecimal("discount_amount"), rs.getInt("balance_after"),
                            Tier.valueOf(rs.getString("tier_after")), rs.getString("reference"),
                            rs.getObject("created_at", LocalDateTime.class)), userId);
        });
    }

    // ---------------------------------------------------------------- helpers

    /** Always called before a database transaction starts, so no lock is held while calling Module 4. */
    private List<CheckoutReceipt> readBookings() {
        List<CheckoutReceipt> all = bookings.get();
        if (all == null) {
            throw new Module5Exception("BOOKING_VERIFICATION_UNAVAILABLE",
                    "Module 4 is not running, so the booking cannot be checked and no points are given.");
        }
        return all.stream().filter(Objects::nonNull).toList();
    }

    private static BigDecimal discountFor(int points, LoyaltyPolicy rules) {
        return BigDecimal.valueOf(points).divide(BigDecimal.valueOf(rules.pointsPerRinggitDiscount()), 2, RoundingMode.DOWN);
    }

    private static State lock(Connection conn, int userId) throws SQLException {
        return read(conn, userId, " FOR UPDATE");
    }

    private static State read(Connection conn, int userId, String suffix) throws SQLException {
        return query(conn, "SELECT points_balance, lifetime_points, tier FROM m5_loyalty_accounts WHERE user_id = ?" + suffix,
                rs -> new State(rs.getInt(1), rs.getInt(2), Tier.valueOf(rs.getString(3))), userId)
                .stream().findFirst()
                .orElseThrow(() -> new Module5Exception("USER_NOT_FOUND", "No Module 5 account found for user " + userId + "."));
    }

    private static void requireActive(Connection conn, int userId) throws SQLException {
        if (!AccountService.find(conn, userId).active()) {
            throw new Module5Exception("ACCOUNT_DEACTIVATED", "Loyalty points cannot be used on deactivated account " + userId + ".");
        }
    }

    private static boolean referenceExists(Connection conn, String reference) throws SQLException {
        return !query(conn, "SELECT 1 FROM m5_loyalty_transactions WHERE reference = ?", rs -> 1, reference).isEmpty();
    }

    private void save(Connection conn, int userId, State s) throws SQLException {
        update(conn, "UPDATE m5_loyalty_accounts SET points_balance = ?, lifetime_points = ?, tier = ?, updated_at = ? WHERE user_id = ?",
                s.balance(), s.lifetime(), s.tier().name(), now(), userId);
    }

    private void addTransaction(Connection conn, int userId, String type, String source, int points, BigDecimal amountPaid,
                                BigDecimal discount, State after, String reference, Integer actorUserId) throws SQLException {
        update(conn, "INSERT INTO m5_loyalty_transactions (user_id, type, source, points, amount_paid, discount_amount, "
                        + "balance_after, tier_after, reference, actor_user_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                userId, type, source, points, amountPaid, discount, after.balance(), after.tier().name(), reference,
                actorUserId, now());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
