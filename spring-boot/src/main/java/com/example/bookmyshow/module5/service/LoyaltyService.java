package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module5.config.LoyaltyPolicyProperties;
import com.example.bookmyshow.module5.dto.*;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionSource;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionType;
import com.example.bookmyshow.module5.enums.MembershipTier;
import com.example.bookmyshow.module5.exception.*;
import com.example.bookmyshow.module5.model.LoyaltyAccount;
import com.example.bookmyshow.module5.model.LoyaltyTransaction;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.LoyaltyAccountRepository;
import com.example.bookmyshow.module5.repository.LoyaltyTransactionRepository;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * M5.3 loyalty points accrual with tier upgrades, and M5.4 points redemption.
 *
 * <p>Rules:
 * <ul>
 *   <li>Points are earned only on CONFIRMED Module 4 bookings, at most once per booking reference
 *       (enforced by a unique constraint on the ledger reference).</li>
 *   <li>Tier is based on lifetime points earned, so redemptions never downgrade a member.</li>
 *   <li>Gap 6 boundary: points are not clawed back when a booking is later cancelled.</li>
 *   <li>Every balance change writes an append-only {@link LoyaltyTransaction} and an audit record.</li>
 * </ul>
 *
 * <p>Module 4's {@link BookingOrderRepository} is resolved lazily through {@link ObjectProvider}, so Module 5
 * still starts if Module 4 is absent (accrual then fails safely with BOOKING_VERIFICATION_UNAVAILABLE).
 */
@Service
public class LoyaltyService {

    private static final Logger log = LoggerFactory.getLogger(LoyaltyService.class);

    private final LoyaltyAccountRepository loyaltyAccountRepository;
    private final LoyaltyTransactionRepository loyaltyTransactionRepository;
    private final UserAccountRepository userAccountRepository;
    private final UserRepository userRepository;
    private final ObjectProvider<BookingOrderRepository> bookingOrderRepositoryProvider;
    private final AuditLogService auditLogService;
    private final LoyaltyPolicyProperties policy;
    private final Clock clock;

    public LoyaltyService(LoyaltyAccountRepository loyaltyAccountRepository,
                          LoyaltyTransactionRepository loyaltyTransactionRepository,
                          UserAccountRepository userAccountRepository,
                          UserRepository userRepository,
                          ObjectProvider<BookingOrderRepository> bookingOrderRepositoryProvider,
                          AuditLogService auditLogService,
                          LoyaltyPolicyProperties policy,
                          Clock clock) {
        policy.validate();
        this.loyaltyAccountRepository = loyaltyAccountRepository;
        this.loyaltyTransactionRepository = loyaltyTransactionRepository;
        this.userAccountRepository = userAccountRepository;
        this.userRepository = userRepository;
        this.bookingOrderRepositoryProvider = bookingOrderRepositoryProvider;
        this.auditLogService = auditLogService;
        this.policy = policy;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- accounts

    /** Creates the loyalty account at BRONZE with zero points if the user does not have one yet. */
    @Transactional
    public LoyaltyAccount openAccountIfAbsent(int userId) {
        Optional<LoyaltyAccount> existing = loyaltyAccountRepository.findByUserId(userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (!userRepository.existsById(userId)) {
            throw new UserNotFoundException("USER_NOT_FOUND", "User not found: " + userId);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        return loyaltyAccountRepository.save(LoyaltyAccount.builder()
                .userId(userId)
                .pointsBalance(0)
                .lifetimePoints(0)
                .tier(MembershipTier.BRONZE)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    // ---------------------------------------------------------------- M5.3 accrual

    /**
     * Contract path used by Module 4 after a checkout commits. The shared contract carries no booking reference,
     * so the newest CONFIRMED booking for this user with exactly this total that has not yet earned points is
     * matched and its reference recorded. This keeps the shared interface unchanged in both frameworks while
     * still guaranteeing one accrual per booking.
     */
    @Transactional
    public AccrualResult accrueForCheckout(int userId, BigDecimal amountPaid) {
        if (amountPaid == null || amountPaid.signum() < 0) {
            throw new LoyaltyValidationException("INVALID_AMOUNT", "amountPaid must be zero or greater.");
        }
        ensureAccountNotDeactivated(userId);
        BigDecimal amount = amountPaid.setScale(2, RoundingMode.HALF_UP);

        if (bookingOrderRepositoryProvider.getIfAvailable() == null) {
            throw new LoyaltyValidationException("BOOKING_VERIFICATION_UNAVAILABLE",
                    "Module 4 bookings are unavailable, so the booking cannot be verified for points accrual.");
        }
        String bookingReference = loyaltyTransactionRepository
                .findUnaccruedBookingReferences(userId, BookingStatus.CONFIRMED, amount, PageRequest.of(0, 1))
                .stream()
                .findFirst()
                .orElseThrow(() -> new LoyaltyValidationException("NO_ELIGIBLE_BOOKING",
                        "No confirmed booking without earned points matches userId " + userId
                                + " and amount RM " + amount.toPlainString() + "."));
        return accrue(userId, bookingReference, amount, LoyaltyTransactionSource.MODULE4_CHECKOUT, null);
    }

    /** Staff path: accrue against a named booking. The amount always comes from the booking itself. */
    @Transactional
    public AccrualResult accrueForBooking(AccrualRequest request, Integer actorUserId) {
        String reference = request.getBookingReference().trim().toUpperCase(Locale.ROOT);
        BookingOrderRepository bookings = bookingOrderRepositoryProvider.getIfAvailable();
        if (bookings == null) {
            throw new LoyaltyValidationException("BOOKING_VERIFICATION_UNAVAILABLE",
                    "Module 4 bookings are unavailable, so the booking cannot be verified for points accrual.");
        }
        BookingOrder booking = bookings.findByBookingReference(reference)
                .orElseThrow(() -> new Module5Exception(HttpStatus.NOT_FOUND, "BOOKING_NOT_FOUND",
                        "Booking not found: " + reference));
        if (!Objects.equals(booking.getUserId(), request.getUserId())) {
            throw new LoyaltyValidationException("BOOKING_USER_MISMATCH",
                    "Booking " + reference + " does not belong to user " + request.getUserId() + ".");
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new LoyaltyValidationException("BOOKING_NOT_CONFIRMED",
                    "Only confirmed bookings earn points; booking " + reference + " is " + booking.getStatus() + ".");
        }
        ensureAccountNotDeactivated(request.getUserId());
        return accrue(request.getUserId(), reference, booking.getTotalPaid().setScale(2, RoundingMode.HALF_UP),
                LoyaltyTransactionSource.STAFF_MANUAL, actorUserId);
    }

    private AccrualResult accrue(int userId, String bookingReference, BigDecimal amount,
                                 LoyaltyTransactionSource source, Integer actorUserId) {
        if (loyaltyTransactionRepository.existsByReference(bookingReference)) {
            throw new DuplicateResourceException("POINTS_ALREADY_ACCRUED",
                    "Points have already been accrued for booking " + bookingReference + ".");
        }
        int points = calculatePointsEarned(amount);
        openAccountIfAbsent(userId);
        LoyaltyAccount account = lockAccount(userId);
        MembershipTier previousTier = account.getTier();

        account.setPointsBalance(Math.addExact(account.getPointsBalance(), points));
        account.setLifetimePoints(Math.addExact(account.getLifetimePoints(), points));
        account.setTier(tierFor(account.getLifetimePoints()));
        account.setUpdatedAt(LocalDateTime.now(clock));
        loyaltyAccountRepository.save(account);

        // A zero-point booking (e.g. fully discounted) is still recorded so it is never matched again.
        loyaltyTransactionRepository.save(LoyaltyTransaction.builder()
                .userId(userId)
                .type(LoyaltyTransactionType.EARN)
                .source(source)
                .points(points)
                .amountPaid(amount)
                .balanceAfter(account.getPointsBalance())
                .tierAfter(account.getTier())
                .reference(bookingReference)
                .actorUserId(actorUserId)
                .createdAt(LocalDateTime.now(clock))
                .build());

        boolean upgraded = account.getTier() != previousTier;
        auditLogService.record(userId, actorUserId, AuditAction.POINTS_ACCRUED,
                "+" + points + " points for booking " + bookingReference
                        + (upgraded ? "; tier upgraded " + previousTier + " -> " + account.getTier() : ""));
        log.info("Loyalty accrual: userId={} booking={} points={} tier={}",
                userId, bookingReference, points, account.getTier());

        return new AccrualResult(userId, bookingReference, points, account.getPointsBalance(),
                account.getLifetimePoints(), previousTier, account.getTier(), upgraded);
    }

    // ---------------------------------------------------------------- M5.4 redemption

    /**
     * Contract path used by Module 4 inside its checkout transaction, after payment validation has passed.
     * This method joins that transaction, so if checkout later fails the deduction is rolled back with it.
     */
    @Transactional
    public RedemptionResponse redeemForCheckout(int userId, int points) {
        return redeem(userId, points, "RDM-" + UUID.randomUUID(), LoyaltyTransactionSource.MODULE4_CHECKOUT, null);
    }

    /** Customer path. The client's requestId makes retries idempotent: the same request never deducts twice. */
    @Transactional
    public RedemptionResponse redeemForCustomer(int userId, RedemptionRequest request) {
        String reference = "REQ-" + userId + "-" + request.getRequestId().trim();
        return redeem(userId, request.getPoints(), reference, LoyaltyTransactionSource.CUSTOMER_REQUEST, userId);
    }

    private RedemptionResponse redeem(int userId, int points, String reference,
                                      LoyaltyTransactionSource source, Integer actorUserId) {
        validateRedemptionPoints(points);
        ensureAccountNotDeactivated(userId);
        if (loyaltyTransactionRepository.existsByReference(reference)) {
            throw new DuplicateResourceException("DUPLICATE_REDEMPTION",
                    "This redemption request has already been processed.");
        }
        LoyaltyAccount account = loyaltyAccountRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> insufficient(0, points));
        if (account.getPointsBalance() < points) {
            throw insufficient(account.getPointsBalance(), points);
        }

        BigDecimal discount = calculateDiscount(points);
        account.setPointsBalance(account.getPointsBalance() - points);
        account.setUpdatedAt(LocalDateTime.now(clock));
        loyaltyAccountRepository.save(account);

        loyaltyTransactionRepository.save(LoyaltyTransaction.builder()
                .userId(userId)
                .type(LoyaltyTransactionType.REDEEM)
                .source(source)
                .points(points)
                .discountAmount(discount)
                .balanceAfter(account.getPointsBalance())
                .tierAfter(account.getTier())
                .reference(reference)
                .actorUserId(actorUserId)
                .createdAt(LocalDateTime.now(clock))
                .build());
        auditLogService.record(userId, actorUserId, AuditAction.POINTS_REDEEMED,
                "-" + points + " points for RM " + discount.toPlainString() + " discount (" + source + ")");
        log.info("Loyalty redemption: userId={} points={} discount={} source={}", userId, points, discount, source);

        return RedemptionResponse.builder()
                .userId(userId)
                .pointsRedeemed(points)
                .discountAmount(discount)
                .remainingBalance(account.getPointsBalance())
                .tier(account.getTier())
                .reference(reference)
                .build();
    }

    /** Validates a redemption amount and returns the discount it would give, without changing anything. */
    public BigDecimal previewDiscount(int points) {
        validateRedemptionPoints(points);
        return calculateDiscount(points);
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public LoyaltySummaryResponse getSummary(int userId) {
        LoyaltyAccount account = findAccountOrEmpty(userId);
        MembershipTier next = nextTier(account.getTier());
        return LoyaltySummaryResponse.builder()
                .userId(userId)
                .pointsBalance(account.getPointsBalance())
                .lifetimePoints(account.getLifetimePoints())
                .tier(account.getTier())
                .nextTier(next)
                .pointsToNextTier(pointsToNextTier(account.getLifetimePoints(), next))
                .redeemableValue(calculateDiscount(account.getPointsBalance()))
                .build();
    }

    @Transactional(readOnly = true)
    public MembershipResponse getMembership(int userId) {
        LoyaltyAccount account = findAccountOrEmpty(userId);
        MembershipTier next = nextTier(account.getTier());
        return MembershipResponse.builder()
                .userId(userId)
                .tier(account.getTier())
                .lifetimePoints(account.getLifetimePoints())
                .nextTier(next)
                .pointsToNextTier(pointsToNextTier(account.getLifetimePoints(), next))
                .policy(getPolicy())
                .build();
    }

    @Transactional(readOnly = true)
    public List<LoyaltyTransactionResponse> getHistory(int userId) {
        requireUserExists(userId);
        return loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .map(Module5Mapper::toTransactionResponse)
                .toList();
    }

    public MembershipPolicyResponse getPolicy() {
        return MembershipPolicyResponse.builder()
                .pointsPerRinggit(policy.getPointsPerRinggit())
                .silverThreshold(policy.getSilverThreshold())
                .goldThreshold(policy.getGoldThreshold())
                .pointsPerRinggitDiscount(policy.getPointsPerRinggitDiscount())
                .minRedeemPoints(policy.getMinRedeemPoints())
                .redeemBlockSize(policy.getRedeemBlockSize())
                .build();
    }

    // ---------------------------------------------------------------- rules

    int calculatePointsEarned(BigDecimal amount) {
        return amount.multiply(BigDecimal.valueOf(policy.getPointsPerRinggit()))
                .setScale(0, RoundingMode.FLOOR)
                .intValueExact();
    }

    BigDecimal calculateDiscount(int points) {
        return BigDecimal.valueOf(points)
                .divide(BigDecimal.valueOf(policy.getPointsPerRinggitDiscount()), 2, RoundingMode.DOWN);
    }

    MembershipTier tierFor(int lifetimePoints) {
        if (lifetimePoints >= policy.getGoldThreshold()) {
            return MembershipTier.GOLD;
        }
        if (lifetimePoints >= policy.getSilverThreshold()) {
            return MembershipTier.SILVER;
        }
        return MembershipTier.BRONZE;
    }

    private MembershipTier nextTier(MembershipTier tier) {
        return switch (tier) {
            case BRONZE -> MembershipTier.SILVER;
            case SILVER -> MembershipTier.GOLD;
            case GOLD -> null;
        };
    }

    private int pointsToNextTier(int lifetimePoints, MembershipTier next) {
        if (next == null) {
            return 0;
        }
        int threshold = next == MembershipTier.SILVER ? policy.getSilverThreshold() : policy.getGoldThreshold();
        return Math.max(0, threshold - lifetimePoints);
    }

    private void validateRedemptionPoints(int points) {
        if (points < policy.getMinRedeemPoints() || points % policy.getRedeemBlockSize() != 0) {
            throw new LoyaltyValidationException("INVALID_REDEMPTION_POINTS",
                    "Points to redeem must be at least " + policy.getMinRedeemPoints()
                            + " and a multiple of " + policy.getRedeemBlockSize() + ".");
        }
    }

    private LoyaltyValidationException insufficient(int balance, int requested) {
        return new LoyaltyValidationException("INSUFFICIENT_POINTS",
                "Insufficient loyalty points: balance " + balance + ", requested " + requested + ".");
    }

    /** Users without a Module 5 login (e.g. seeded Module 4 customers) can still earn points; deactivated accounts cannot. */
    private void ensureAccountNotDeactivated(int userId) {
        Optional<UserAccount> account = userAccountRepository.findById(userId);
        if (account.isPresent() && !account.get().isActive()) {
            throw new AccountDeactivatedException("ACCOUNT_DEACTIVATED",
                    "Loyalty operations are not allowed for deactivated account " + userId + ".");
        }
    }

    private LoyaltyAccount lockAccount(int userId) {
        return loyaltyAccountRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new IllegalStateException("Loyalty account missing for user " + userId));
    }

    private LoyaltyAccount findAccountOrEmpty(int userId) {
        requireUserExists(userId);
        return loyaltyAccountRepository.findByUserId(userId).orElseGet(() -> LoyaltyAccount.builder()
                .userId(userId).pointsBalance(0).lifetimePoints(0).tier(MembershipTier.BRONZE).build());
    }

    private void requireUserExists(int userId) {
        if (!userRepository.existsById(userId)) {
            throw new UserNotFoundException("USER_NOT_FOUND", "User not found: " + userId);
        }
    }

    public record AccrualResult(int userId, String bookingReference, int pointsEarned, int pointsBalance,
                                int lifetimePoints, MembershipTier previousTier, MembershipTier tier,
                                boolean tierUpgraded) {
    }
}
