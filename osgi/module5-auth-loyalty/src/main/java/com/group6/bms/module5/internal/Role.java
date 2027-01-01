package com.group6.bms.module5.internal;

import java.util.Locale;

/** Roles in rising order of privilege: ADMIN includes CINEMA_STAFF, which includes CUSTOMER (same as Spring Boot). */
enum Role {
    CUSTOMER,
    CINEMA_STAFF,
    ADMIN;

    boolean includes(Role required) {
        return ordinal() >= required.ordinal();
    }

    /** Case-insensitive; accepts a ROLE_ prefix and STAFF as a short form of CINEMA_STAFF. */
    static Role parse(String name) {
        String clean = name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
        if (clean.startsWith("ROLE_")) {
            clean = clean.substring(5);
        }
        if (clean.equals("STAFF")) {
            return CINEMA_STAFF;
        }
        for (Role role : values()) {
            if (role.name().equals(clean)) {
                return role;
            }
        }
        throw new Module5Exception("INVALID_ROLE", "Role must be ADMIN, CINEMA_STAFF or CUSTOMER.");
    }
}
