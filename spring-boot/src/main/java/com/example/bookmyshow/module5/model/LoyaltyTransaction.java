package com.example.bookmyshow.module5.model;

import com.example.bookmyshow.module5.enums.LoyaltyTransactionSource;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionType;
import com.example.bookmyshow.module5.enums.MembershipTier;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Append-only loyalty ledger entry. The unique {@code reference} is the idempotency guard:
 * an EARN row stores the Module 4 booking reference (one accrual per booking) and a REDEEM row stores
 * a generated or client-supplied redemption reference (one redemption per request).
 */
@Entity
@Table(name = "m5_loyalty_transactions",
        uniqueConstraints = @UniqueConstraint(name = "uk_m5_loyalty_tx_reference", columnNames = "reference"),
        indexes = @Index(name = "idx_m5_loyalty_tx_user", columnList = "user_id"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Integer userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private LoyaltyTransactionType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LoyaltyTransactionSource source;

    /** Never negative; the type says whether points were added or deducted (0 for a zero-value booking). */
    @Column(nullable = false)
    private int points;

    /** Booking amount the points were earned on (EARN only). */
    @Column(precision = 10, scale = 2)
    private BigDecimal amountPaid;

    /** Ringgit discount granted (REDEEM only). */
    @Column(precision = 10, scale = 2)
    private BigDecimal discountAmount;

    @Column(nullable = false)
    private int balanceAfter;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MembershipTier tierAfter;

    @Column(nullable = false, length = 100)
    private String reference;

    /** User who performed the action, or null when triggered by a peer module. */
    private Integer actorUserId;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
