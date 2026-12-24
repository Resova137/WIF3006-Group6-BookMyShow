package com.example.bookmyshow.module5.enums;

import java.util.List;
import java.util.Locale;

/**
 * Module 5 RBAC roles, named exactly as in the shared {@code AuthLoyaltyService} contract.
 * Roles are hierarchical: ADMIN includes CINEMA_STAFF, which includes CUSTOMER.
 */
public enum Role {
    CUSTOMER,
    CINEMA_STAFF,
    ADMIN;

    /** Spring Security authority names granted to this role, including every role it implies. */
    public List<String> grantedAuthorities() {
        return switch (this) {
            case ADMIN -> List.of("ROLE_ADMIN", "ROLE_CINEMA_STAFF", "ROLE_CUSTOMER");
            case CINEMA_STAFF -> List.of("ROLE_CINEMA_STAFF", "ROLE_CUSTOMER");
            case CUSTOMER -> List.of("ROLE_CUSTOMER");
        };
    }

    /** True when this role satisfies {@code required} under the role hierarchy. */
    public boolean includes(Role required) {
        return this.ordinal() >= required.ordinal();
    }

    /**
     * Parses a role name leniently: case-insensitive, optional {@code ROLE_} prefix,
     * and {@code STAFF} accepted as an alias of {@code CINEMA_STAFF}.
     *
     * @throws IllegalArgumentException if the name is blank or unknown
     */
    public static Role parse(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Role name must not be blank.");
        }
        String normalised = name.trim().toUpperCase(Locale.ROOT);
        if (normalised.startsWith("ROLE_")) {
            normalised = normalised.substring(5);
        }
        if (normalised.equals("STAFF")) {
            return CINEMA_STAFF;
        }
        return Role.valueOf(normalised);
    }
}
