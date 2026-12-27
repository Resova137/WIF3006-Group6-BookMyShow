package com.group6.bms.module5.internal;

import com.group6.bms.api.module5.AuthLoyaltyService;
import com.group6.bms.api.module5.CheckoutRedemptionService;
import com.group6.bms.module5.internal.AccountService.Login;
import com.group6.bms.module5.internal.LoyaltyService.Accrual;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The shared Module 5 service that Modules 1-4 find in the OSGi Service Registry. A thin adapter that turns
 * Module 5's results into the maps promised by the contract (same keys as the Spring Boot version).
 * The mandatory reference means the service is only registered while {@link Module5Operations} is running.
 */
@Component(service = {AuthLoyaltyService.class, CheckoutRedemptionService.class}, immediate = true)
public class AuthLoyaltyServiceImpl implements AuthLoyaltyService, CheckoutRedemptionService {

    private Module5Operations operations;

    @Reference
    protected void setOperations(Module5Operations operations) {
        this.operations = operations;
    }

    @Override
    public Map<String, Object> authenticateAndIssueToken(String email, String rawPassword) {
        Login login = operations.accounts().login(email, rawPassword);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", login.accessToken());
        m.put("tokenType", "Bearer");
        m.put("expiresInSeconds", login.expiresInSeconds());
        m.put("expiresAt", login.expiresAt().toString());
        m.put("userId", login.account().userId());
        m.put("email", login.account().email());
        m.put("role", login.account().role().name());
        return m;
    }

    @Override
    public boolean hasRole(int userId, String requiredRole) {
        return operations.accounts().hasRole(userId, requiredRole);
    }

    @Override
    public Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid) {
        Accrual a = operations.loyalty().accrueForCheckout(userId, amountPaid);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", a.userId());
        m.put("bookingReference", a.bookingReference());
        m.put("pointsEarned", a.pointsEarned());
        m.put("pointsBalance", a.pointsBalance());
        m.put("lifetimePoints", a.lifetimePoints());
        m.put("previousTier", a.previousTier().name());
        m.put("tier", a.tier().name());
        m.put("tierUpgraded", a.tierUpgraded());
        return m;
    }

    @Override
    public BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem) {
        return operations.loyalty().redeemForPeer(userId, pointsToRedeem).discountAmount();
    }

    @Override
    public BigDecimal redeemForCheckout(int userId, int points, String holdToken, String checkoutReference) {
        return operations.loyalty().redeemForCheckout(userId, points, holdToken, checkoutReference).discountAmount();
    }

    @Override
    public void confirmCheckoutRedemption(String checkoutReference) {
        operations.loyalty().confirmCheckoutRedemption(checkoutReference);
    }

    @Override
    public boolean reverseCheckoutRedemption(int userId, String checkoutReference) {
        return operations.loyalty().reverseCheckoutRedemption(userId, checkoutReference);
    }

    /** The contract has no actor, so the audit log shows the change as made by another module. */
    @Override
    public List<Map<String, Object>> setAccountActiveAndGetAudit(int userId, boolean active, String reason) {
        operations.accounts().setActive(userId, active, reason, null);
        return operations.accounts().auditLog(userId).stream().map(AuthLoyaltyServiceImpl::toMap).toList();
    }

    private static Map<String, Object> toMap(AuditLog.Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("targetUserId", e.targetUserId());
        m.put("actorUserId", e.actorUserId());
        m.put("action", e.action());
        m.put("details", e.details());
        m.put("createdAt", e.createdAt().toString());
        return m;
    }
}
