package com.example.bookmyshow.module5.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Pure Java service contract slot for Module 5: User Authentication, RBAC and Loyalty Membership.
 * Assigned Owner: Sanchay A/L Ravindran (24004588).
 * Teammate implements this interface with a Spring @Service on branch feature/module-5.
 */
public interface AuthLoyaltyService {

    /** M5.1 User registration and password-hashed JWT login. */
    Map<String, Object> authenticateAndIssueToken(String email, String rawPassword);

    /** M5.2 Role-based access control check (ADMIN, CINEMA_STAFF, CUSTOMER). */
    boolean hasRole(int userId, String requiredRole);

    /** M5.3 Loyalty points accrual and automatic tier upgrade (BRONZE, SILVER, GOLD). */
    Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid);

    /** M5.4 Loyalty points redemption for ticket discount. */
    BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem);

    /** M5.5 Account deactivation/reactivation and user activity audit log retrieval. */
    List<Map<String, Object>> setAccountActiveAndGetAudit(int userId, boolean active, String reason);
}
