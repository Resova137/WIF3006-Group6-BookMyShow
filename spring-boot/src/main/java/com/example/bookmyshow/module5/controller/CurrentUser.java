package com.example.bookmyshow.module5.controller;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/** Resolves the authenticated user's id (the JWT subject) and enforces "own data unless staff" access. */
final class CurrentUser {

    private CurrentUser() {
    }

    static int id(Authentication authentication) {
        return Integer.parseInt(authentication.getName());
    }

    static boolean isStaff(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_CINEMA_STAFF"::equals);
    }

    /** Customers may only act on their own id; cinema staff and admins may name another user. */
    static int resolveTarget(Integer requestedUserId, Authentication authentication) {
        int self = id(authentication);
        if (requestedUserId == null || requestedUserId == self) {
            return self;
        }
        if (isStaff(authentication)) {
            return requestedUserId;
        }
        throw new AccessDeniedException("Customers may only access their own account.");
    }
}
