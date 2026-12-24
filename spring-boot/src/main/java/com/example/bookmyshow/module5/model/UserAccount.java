package com.example.bookmyshow.module5.model;

import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.module5.enums.Role;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Module 5 credential and RBAC extension of the upstream {@link User} profile.
 * Shares its primary key with {@code users.id} (one-to-one via {@code @MapsId}), so the same userId is
 * used by Module 4 bookings and by Module 5 without duplicating the upstream user table.
 * The BCrypt hash is never serialised: entities are always mapped to DTOs before leaving the service layer.
 */
@Entity
@Table(name = "m5_user_accounts",
        uniqueConstraints = @UniqueConstraint(name = "uk_m5_user_accounts_email", columnNames = "email"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserAccount {

    @Id
    private Integer userId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    /** Normalised (trimmed, lower-case) login email. */
    @Column(nullable = false, length = 120)
    private String email;

    @Column(nullable = false, length = 72)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime lastLoginAt;

    private LocalDateTime deactivatedAt;

    @Version
    private Long version;
}
