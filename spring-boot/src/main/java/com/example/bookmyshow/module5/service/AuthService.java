package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module5.dto.AuthResponse;
import com.example.bookmyshow.module5.dto.RegisterRequest;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.exception.AccountDeactivatedException;
import com.example.bookmyshow.module5.exception.DuplicateResourceException;
import com.example.bookmyshow.module5.exception.InvalidCredentialsException;
import com.example.bookmyshow.module5.exception.Module5Exception;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * M5.1 registration and login. Passwords are stored only as BCrypt hashes and are never logged or returned.
 * Login failures give one generic message whether or not the email exists, and run a dummy BCrypt check for
 * unknown emails so response timing does not reveal which emails are registered.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String INVALID_LOGIN = "Invalid email or password.";
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final UserAccountRepository userAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final LoyaltyService loyaltyService;
    private final AuditLogService auditLogService;
    private final Clock clock;
    private final String dummyPasswordHash;

    public AuthService(UserRepository userRepository,
                       UserAccountRepository userAccountRepository,
                       PasswordEncoder passwordEncoder,
                       JwtTokenService jwtTokenService,
                       LoyaltyService loyaltyService,
                       AuditLogService auditLogService,
                       Clock clock) {
        this.userRepository = userRepository;
        this.userAccountRepository = userAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.loyaltyService = loyaltyService;
        this.auditLogService = auditLogService;
        this.clock = clock;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** Self-service registration. The role is always CUSTOMER, whatever the request contains. */
    @Transactional
    public UserAccountResponse register(RegisterRequest request) {
        UserAccount account = createAccount(request.getName(), request.getEmail(), request.getPassword(),
                request.getAge(), request.getMobNo(), Role.CUSTOMER);
        auditLogService.record(account.getUserId(), null, AuditAction.ACCOUNT_REGISTERED,
                "Self-registration as " + Role.CUSTOMER);
        return Module5Mapper.toUserAccountResponse(account);
    }

    /**
     * Creates the upstream {@link User} profile, the Module 5 credential record and an empty loyalty account.
     * Used by registration (always CUSTOMER) and by the environment-driven bootstrap admin.
     */
    @Transactional
    public UserAccount createAccount(String name, String rawEmail, String rawPassword,
                                     Integer age, String mobNo, Role role) {
        String email = normaliseEmail(rawEmail);
        if (email.isEmpty()) {
            throw new Module5Exception(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "email is required");
        }
        if (userAccountRepository.existsByEmail(email) || userAccountRepository.existsUpstreamUserWithEmail(email)) {
            throw new DuplicateResourceException("EMAIL_ALREADY_REGISTERED", "An account with this email already exists.");
        }
        validatePasswordLength(rawPassword);

        User user = userRepository.save(User.builder()
                .name(name.trim())
                .age(age)
                .mobNo(mobNo)
                .email(email)
                .build());
        UserAccount account = userAccountRepository.save(UserAccount.builder()
                .user(user)
                .email(email)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .role(role)
                .active(true)
                .createdAt(LocalDateTime.now(clock))
                .build());
        loyaltyService.openAccountIfAbsent(account.getUserId());
        log.info("Module 5 account created: userId={} role={}", account.getUserId(), role);
        return account;
    }

    /**
     * Verifies credentials and issues a JWT. Failed and blocked attempts are audited, and the audit rows are
     * kept even though the method throws (noRollbackFor).
     */
    @Transactional(noRollbackFor = Module5Exception.class)
    public AuthResponse login(String rawEmail, String rawPassword) {
        String email = normaliseEmail(rawEmail);
        String password = rawPassword == null ? "" : rawPassword;

        Optional<UserAccount> found = email.isEmpty() ? Optional.empty() : userAccountRepository.findByEmail(email);
        if (found.isEmpty()) {
            passwordEncoder.matches(password, dummyPasswordHash);
            throw new InvalidCredentialsException("INVALID_CREDENTIALS", INVALID_LOGIN);
        }
        UserAccount account = found.get();
        if (!passwordEncoder.matches(password, account.getPasswordHash())) {
            auditLogService.record(account.getUserId(), null, AuditAction.LOGIN_FAILED, "Incorrect password");
            throw new InvalidCredentialsException("INVALID_CREDENTIALS", INVALID_LOGIN);
        }
        if (!account.isActive()) {
            auditLogService.record(account.getUserId(), null, AuditAction.LOGIN_BLOCKED_INACTIVE,
                    "Login refused: account is deactivated");
            throw new AccountDeactivatedException("ACCOUNT_DEACTIVATED",
                    "This account has been deactivated. Please contact an administrator.");
        }

        account.setLastLoginAt(LocalDateTime.now(clock));
        userAccountRepository.save(account);
        auditLogService.record(account.getUserId(), null, AuditAction.LOGIN_SUCCEEDED, "JWT issued");

        JwtTokenService.IssuedToken token = jwtTokenService.issue(account);
        return AuthResponse.builder()
                .accessToken(token.value())
                .tokenType("Bearer")
                .expiresInSeconds(token.ttlSeconds())
                .expiresAt(token.expiresAt())
                .userId(account.getUserId())
                .email(account.getEmail())
                .role(account.getRole())
                .build();
    }

    /** Trimmed, lower-case form used for every stored and looked-up login email. */
    public static String normaliseEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** BCrypt ignores bytes after 72, so a longer (e.g. multi-byte) password is rejected rather than truncated. */
    private static void validatePasswordLength(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 8) {
            throw new Module5Exception(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "password must be at least 8 characters");
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new Module5Exception(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "password must be at most 72 bytes");
        }
    }
}
