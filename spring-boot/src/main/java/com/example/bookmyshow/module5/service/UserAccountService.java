package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module5.dto.AuditLogResponse;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.exception.InvalidStateTransitionException;
import com.example.bookmyshow.module5.exception.Module5Exception;
import com.example.bookmyshow.module5.exception.UserNotFoundException;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * M5.2 role management and M5.5 account deactivation/reactivation. Accounts are never deleted: deactivation
 * only flips the active flag, and every change is written to the audit log.
 *
 * <p>Safeguards: administrators cannot change their own role or deactivate themselves, and the last active
 * ADMIN can neither be demoted nor deactivated, so the system can never be left without an administrator.
 */
@Service
public class UserAccountService {

    private static final Logger log = LoggerFactory.getLogger(UserAccountService.class);
    private static final int MAX_REASON = 200;

    private final UserAccountRepository userAccountRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final Clock clock;

    public UserAccountService(UserAccountRepository userAccountRepository,
                              UserRepository userRepository,
                              AuditLogService auditLogService,
                              Clock clock) {
        this.userAccountRepository = userAccountRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<UserAccountResponse> listAccounts() {
        return userAccountRepository.findAllWithProfile().stream()
                .map(Module5Mapper::toUserAccountResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public UserAccountResponse getAccount(int userId) {
        return Module5Mapper.toUserAccountResponse(findAccount(userId));
    }

    @Transactional
    public UserAccountResponse changeRole(int targetUserId, Role newRole, Integer actorUserId) {
        UserAccount account = findAccount(targetUserId);
        if (Objects.equals(actorUserId, targetUserId)) {
            throw new InvalidStateTransitionException("SELF_ROLE_CHANGE", "Administrators cannot change their own role.");
        }
        Role oldRole = account.getRole();
        if (oldRole == newRole) {
            throw new InvalidStateTransitionException("ROLE_UNCHANGED", "User " + targetUserId + " already has role " + newRole + ".");
        }
        if (oldRole == Role.ADMIN && account.isActive() && userAccountRepository.countByRoleAndActiveTrue(Role.ADMIN) <= 1) {
            throw new InvalidStateTransitionException("LAST_ADMIN", "The last active administrator cannot be demoted.");
        }
        account.setRole(newRole);
        userAccountRepository.save(account);
        auditLogService.record(targetUserId, actorUserId, AuditAction.ROLE_CHANGED, oldRole + " -> " + newRole);
        log.info("Role changed: userId={} {} -> {} by actor={}", targetUserId, oldRole, newRole, actorUserId);
        return Module5Mapper.toUserAccountResponse(account);
    }

    /**
     * Deactivates or reactivates an account. Only valid transitions are allowed (ACTIVE -> INACTIVE and
     * INACTIVE -> ACTIVE), and a reason is always required for the audit trail.
     *
     * @param actorUserId the administrator performing the change, or null when requested by a peer module
     */
    @Transactional
    public UserAccountResponse setActive(int targetUserId, boolean active, String reason, Integer actorUserId) {
        String cleanReason = reason == null ? "" : reason.trim();
        if (cleanReason.isEmpty()) {
            throw new Module5Exception(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "A reason is required for account status changes.");
        }
        if (cleanReason.length() > MAX_REASON) {
            cleanReason = cleanReason.substring(0, MAX_REASON);
        }
        UserAccount account = findAccount(targetUserId);
        if (account.isActive() == active) {
            throw new InvalidStateTransitionException(active ? "ACCOUNT_ALREADY_ACTIVE" : "ACCOUNT_ALREADY_INACTIVE",
                    "User " + targetUserId + " is already " + (active ? "active" : "inactive") + ".");
        }
        if (!active) {
            if (Objects.equals(actorUserId, targetUserId)) {
                throw new InvalidStateTransitionException("SELF_DEACTIVATION", "Administrators cannot deactivate their own account.");
            }
            if (account.getRole() == Role.ADMIN && userAccountRepository.countByRoleAndActiveTrue(Role.ADMIN) <= 1) {
                throw new InvalidStateTransitionException("LAST_ADMIN", "The last active administrator cannot be deactivated.");
            }
        }
        account.setActive(active);
        account.setDeactivatedAt(active ? null : LocalDateTime.now(clock));
        userAccountRepository.save(account);
        auditLogService.record(targetUserId, actorUserId,
                active ? AuditAction.ACCOUNT_REACTIVATED : AuditAction.ACCOUNT_DEACTIVATED, cleanReason);
        log.info("Account {}: userId={} by actor={}", active ? "reactivated" : "deactivated", targetUserId, actorUserId);
        return Module5Mapper.toUserAccountResponse(account);
    }

    @Transactional(readOnly = true)
    public List<AuditLogResponse> getAuditLogs(int userId) {
        if (!userRepository.existsById(userId)) {
            throw new UserNotFoundException("USER_NOT_FOUND", "User not found: " + userId);
        }
        return auditLogService.findForUser(userId);
    }

    /** Contract check for peer modules: false for unknown, inactive or insufficiently privileged accounts. */
    @Transactional(readOnly = true)
    public boolean hasRole(int userId, String requiredRole) {
        Role required;
        try {
            required = Role.parse(requiredRole);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        return userAccountRepository.findById(userId)
                .filter(UserAccount::isActive)
                .map(a -> a.getRole().includes(required))
                .orElse(false);
    }

    private UserAccount findAccount(int userId) {
        return userAccountRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("USER_NOT_FOUND", "No Module 5 account found for user " + userId + "."));
    }
}
