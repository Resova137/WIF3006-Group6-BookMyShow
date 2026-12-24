package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.example.bookmyshow.module5.dto.AuthResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring implementation of the shared Module 5 contract {@link AuthLoyaltyService}, which peer modules resolve
 * optionally through {@code ObjectProvider<AuthLoyaltyService>}. It is a thin adapter: the business logic sits in
 * {@link AuthService}, {@link LoyaltyService} and {@link UserAccountService}, which the Module 5 REST API also uses.
 *
 * <p>{@code bms.module5.peer-service.enabled=false} withdraws only this adapter, so peer modules see Module 5 as
 * absent while its own REST API keeps working. Module 4's tests use this to exercise their "Module 5 unavailable"
 * paths and to supply their own stub.
 *
 * <p>Errors are thrown as {@link com.example.bookmyshow.module5.exception.Module5Exception} subclasses (unchecked)
 * with a stable error code and message.
 */
@Service
@ConditionalOnProperty(prefix = "bms.module5.peer-service", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AuthLoyaltyServiceImpl implements AuthLoyaltyService {

    private final AuthService authService;
    private final LoyaltyService loyaltyService;
    private final UserAccountService userAccountService;

    public AuthLoyaltyServiceImpl(AuthService authService,
                                  LoyaltyService loyaltyService,
                                  UserAccountService userAccountService) {
        this.authService = authService;
        this.loyaltyService = loyaltyService;
        this.userAccountService = userAccountService;
    }

    /** M5.1: returns accessToken, tokenType, expiresInSeconds, expiresAt, userId, email and role. */
    @Override
    public Map<String, Object> authenticateAndIssueToken(String email, String rawPassword) {
        AuthResponse auth = authService.login(email, rawPassword);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accessToken", auth.getAccessToken());
        result.put("tokenType", auth.getTokenType());
        result.put("expiresInSeconds", auth.getExpiresInSeconds());
        result.put("expiresAt", auth.getExpiresAt().toString());
        result.put("userId", auth.getUserId());
        result.put("email", auth.getEmail());
        result.put("role", auth.getRole().name());
        return result;
    }

    /** M5.2: role hierarchy ADMIN > CINEMA_STAFF > CUSTOMER; "STAFF" is accepted as an alias of CINEMA_STAFF. */
    @Override
    public boolean hasRole(int userId, String requiredRole) {
        return userAccountService.hasRole(userId, requiredRole);
    }

    /**
     * M5.3: called by Module 4 after a booking commits. Earns points once per confirmed booking and upgrades the
     * tier when a threshold is crossed.
     */
    @Override
    @Transactional
    public Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid) {
        LoyaltyService.AccrualResult r = loyaltyService.accrueForCheckout(userId, amountPaid);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", r.userId());
        result.put("bookingReference", r.bookingReference());
        result.put("pointsEarned", r.pointsEarned());
        result.put("pointsBalance", r.pointsBalance());
        result.put("lifetimePoints", r.lifetimePoints());
        result.put("previousTier", r.previousTier().name());
        result.put("tier", r.tier().name());
        result.put("tierUpgraded", r.tierUpgraded());
        return result;
    }

    /**
     * M5.4: called by Module 4 inside its checkout transaction, only after payment validation passes.
     * Returns the ringgit discount; insufficient or invalid points raise an exception and deduct nothing.
     */
    @Override
    @Transactional
    public BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem) {
        return loyaltyService.redeemForCheckout(userId, pointsToRedeem).getDiscountAmount();
    }

    /** M5.5: applies the status change (actor recorded as a peer module) and returns the user's audit trail, newest first. */
    @Override
    @Transactional
    public List<Map<String, Object>> setAccountActiveAndGetAudit(int userId, boolean active, String reason) {
        userAccountService.setActive(userId, active, reason, null);
        return userAccountService.getAuditLogs(userId).stream()
                .map(Module5Mapper::toAuditLogMap)
                .toList();
    }
}
