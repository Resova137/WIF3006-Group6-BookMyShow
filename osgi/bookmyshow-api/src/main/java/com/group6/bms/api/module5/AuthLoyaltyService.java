package com.group6.bms.api.module5;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Pure OSGi service interface slot for Module 5: User Authentication, RBAC and Loyalty Membership.
 * Assigned Owner: Sanchay A/L Ravindran (24004588).
 */
public interface AuthLoyaltyService {
    Map<String, Object> authenticateAndIssueToken(String email, String rawPassword);
    boolean hasRole(int userId, String requiredRole);
    Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid);
    BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem);
    List<Map<String, Object>> setAccountActiveAndGetAudit(int userId, boolean active, String reason);
}
