package com.example.bookmyshow.module5.controller;

import com.example.bookmyshow.module5.config.Module5SecurityConfig;
import com.example.bookmyshow.module5.dto.AccountStatusRequest;
import com.example.bookmyshow.module5.dto.AuditLogResponse;
import com.example.bookmyshow.module5.dto.RoleChangeRequest;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.service.UserAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Validated
@RequestMapping("/api/v1/module5/users")
@SecurityRequirement(name = Module5SecurityConfig.BEARER_SCHEME)
@Tag(name = "Module 5: Users, RBAC & Account Status",
        description = "Sanchay A/L Ravindran (24004588) — M5.2 Role-based access control and M5.5 deactivation, reactivation and audit log")
public class UserAccountController {

    private final UserAccountService userAccountService;

    public UserAccountController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @GetMapping("/me")
    @Operation(summary = "M5.2: View my own account (any authenticated role)")
    public UserAccountResponse me(Authentication authentication) {
        return userAccountService.getAccount(CurrentUser.id(authentication));
    }

    @GetMapping
    @PreAuthorize("hasRole('CINEMA_STAFF')")
    @Operation(summary = "M5.2: List all accounts (CINEMA_STAFF or ADMIN)")
    public List<UserAccountResponse> listAccounts() {
        return userAccountService.listAccounts();
    }

    @GetMapping("/{id}")
    @Operation(summary = "M5.2: View one account (own account, or any account for CINEMA_STAFF/ADMIN)")
    public UserAccountResponse getAccount(@PathVariable @Positive int id, Authentication authentication) {
        return userAccountService.getAccount(CurrentUser.resolveTarget(id, authentication));
    }

    @PutMapping("/{id}/role")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "M5.2: Assign a role (ADMIN only; cannot change own role or demote the last admin)")
    public UserAccountResponse changeRole(@PathVariable @Positive int id,
                                          @Valid @RequestBody RoleChangeRequest request,
                                          Authentication authentication) {
        return userAccountService.changeRole(id, request.getRole(), CurrentUser.id(authentication));
    }

    @PatchMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "M5.5: Deactivate an account without deleting it (ADMIN only; reason is audited)")
    public UserAccountResponse deactivate(@PathVariable @Positive int id,
                                          @Valid @RequestBody AccountStatusRequest request,
                                          Authentication authentication) {
        return userAccountService.setActive(id, false, request.getReason(), CurrentUser.id(authentication));
    }

    @PatchMapping("/{id}/reactivate")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "M5.5: Reactivate a deactivated account (ADMIN only; reason is audited)")
    public UserAccountResponse reactivate(@PathVariable @Positive int id,
                                          @Valid @RequestBody AccountStatusRequest request,
                                          Authentication authentication) {
        return userAccountService.setActive(id, true, request.getReason(), CurrentUser.id(authentication));
    }

    @GetMapping("/{id}/audit-logs")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "M5.5: View a user's account activity audit log, newest first (ADMIN only)")
    public List<AuditLogResponse> auditLogs(@PathVariable @Positive int id) {
        return userAccountService.getAuditLogs(id);
    }
}
