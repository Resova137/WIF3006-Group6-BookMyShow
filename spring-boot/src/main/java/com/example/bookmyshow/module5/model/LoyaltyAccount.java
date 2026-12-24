package com.example.bookmyshow.module5.model;

import com.example.bookmyshow.module5.enums.MembershipTier;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Loyalty membership for one upstream user. Tier is derived from lifetime points earned, so redeeming
 * points never downgrades a member.
 */
@Entity
@Table(name = "m5_loyalty_accounts",
        uniqueConstraints = @UniqueConstraint(name = "uk_m5_loyalty_accounts_user", columnNames = "user_id"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Integer userId;

    @Column(nullable = false)
    private int pointsBalance;

    @Column(nullable = false)
    private int lifetimePoints;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MembershipTier tier;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Version
    private Long version;
}
