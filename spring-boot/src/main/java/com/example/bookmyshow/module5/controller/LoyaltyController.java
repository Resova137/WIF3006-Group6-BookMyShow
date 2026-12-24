package com.example.bookmyshow.module5.controller;

import com.example.bookmyshow.module5.config.Module5SecurityConfig;
import com.example.bookmyshow.module5.dto.*;
import com.example.bookmyshow.module5.service.LoyaltyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@Validated
@RequestMapping("/api/v1/module5/loyalty")
@SecurityRequirement(name = Module5SecurityConfig.BEARER_SCHEME)
@Tag(name = "Module 5: Loyalty Membership",
        description = "Sanchay A/L Ravindran (24004588) — M5.3 Points accrual and tier upgrades, M5.4 Points redemption")
public class LoyaltyController {

    private final LoyaltyService loyaltyService;

    public LoyaltyController(LoyaltyService loyaltyService) {
        this.loyaltyService = loyaltyService;
    }

    @GetMapping("/balance")
    @Operation(summary = "M5.4: View points balance and redeemable value (own; staff may pass userId)")
    public LoyaltySummaryResponse balance(
            @Parameter(description = "Staff only: another user's id") @RequestParam(required = false) @Positive Integer userId,
            Authentication authentication) {
        return loyaltyService.getSummary(CurrentUser.resolveTarget(userId, authentication));
    }

    @GetMapping("/membership")
    @Operation(summary = "M5.3: View membership tier, progress to next tier and the configured tier rules")
    public MembershipResponse membership(
            @Parameter(description = "Staff only: another user's id") @RequestParam(required = false) @Positive Integer userId,
            Authentication authentication) {
        return loyaltyService.getMembership(CurrentUser.resolveTarget(userId, authentication));
    }

    @GetMapping("/history")
    @Operation(summary = "M5.3/M5.4: View the earn and redeem transaction history, newest first")
    public List<LoyaltyTransactionResponse> history(
            @Parameter(description = "Staff only: another user's id") @RequestParam(required = false) @Positive Integer userId,
            Authentication authentication) {
        return loyaltyService.getHistory(CurrentUser.resolveTarget(userId, authentication));
    }

    @PostMapping("/accrue")
    @PreAuthorize("hasRole('CINEMA_STAFF')")
    @Operation(summary = "M5.3: Accrue points for a confirmed Module 4 booking (CINEMA_STAFF/ADMIN; once per booking, amount taken from the booking)")
    public ResponseEntity<LoyaltyService.AccrualResult> accrue(@Valid @RequestBody AccrualRequest request,
                                                               Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(loyaltyService.accrueForBooking(request, CurrentUser.id(authentication)));
    }

    @GetMapping("/redeem/preview")
    @Operation(summary = "M5.4: Preview the discount for a number of points without redeeming")
    public Map<String, Object> previewRedemption(@RequestParam int points) {
        return Map.of("points", points, "discountAmount", loyaltyService.previewDiscount(points));
    }

    @PostMapping("/redeem")
    @Operation(summary = "M5.4: Redeem my points for a discount (idempotent per requestId; insufficient points rejected)")
    public ResponseEntity<RedemptionResponse> redeem(@Valid @RequestBody RedemptionRequest request,
                                                     Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(loyaltyService.redeemForCustomer(CurrentUser.id(authentication), request));
    }
}
