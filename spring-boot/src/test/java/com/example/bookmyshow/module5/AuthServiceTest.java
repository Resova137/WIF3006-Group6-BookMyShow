package com.example.bookmyshow.module5;

import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module5.config.Module5Properties;
import com.example.bookmyshow.module5.config.Module5SecurityConfig;
import com.example.bookmyshow.module5.dto.AuthResponse;
import com.example.bookmyshow.module5.dto.RegisterRequest;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.exception.AccountDeactivatedException;
import com.example.bookmyshow.module5.exception.DuplicateResourceException;
import com.example.bookmyshow.module5.exception.InvalidCredentialsException;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.example.bookmyshow.module5.config.LoyaltyPolicyProperties;
import com.example.bookmyshow.module5.repository.LoyaltyAccountRepository;
import com.example.bookmyshow.module5.repository.LoyaltyTransactionRepository;
import com.example.bookmyshow.module5.service.AuthService;
import com.example.bookmyshow.module5.service.JwtTokenService;
import com.example.bookmyshow.module5.service.LoyaltyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unit tests for M5.1 registration, BCrypt hashing and JWT login (no Spring context). */
class AuthServiceTest {

    private static final String PASSWORD = "Secret123";

    private UserRepository userRepository;
    private UserAccountRepository userAccountRepository;
    private LoyaltyAccountRepository loyaltyAccountRepository;
    private RecordingAuditLog audit;
    private PasswordEncoder passwordEncoder;
    private JwtDecoder jwtDecoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        userAccountRepository = mock(UserAccountRepository.class);
        loyaltyAccountRepository = mock(LoyaltyAccountRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneId.of("UTC"));
        audit = new RecordingAuditLog(clock);
        when(userRepository.existsById(42)).thenReturn(true);
        LoyaltyService loyaltyService = new LoyaltyService(loyaltyAccountRepository,
                mock(LoyaltyTransactionRepository.class), userAccountRepository, userRepository,
                new FixedObjectProvider<>(null), audit.service, new LoyaltyPolicyProperties(), clock);

        Module5Properties props = new Module5Properties();
        props.getJwt().setSecret("unit-test-secret-key-that-is-at-least-32-bytes");
        Module5SecurityConfig config = new Module5SecurityConfig();
        SecretKey key = config.module5JwtSigningKey(props);
        jwtDecoder = config.module5JwtDecoder(key, props);
        JwtTokenService tokenService = new JwtTokenService(config.module5JwtEncoder(key), props);

        authService = new AuthService(userRepository, userAccountRepository, passwordEncoder, tokenService,
                loyaltyService, audit.service, clock);

        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(42);
            return u;
        });
        when(userAccountRepository.save(any(UserAccount.class))).thenAnswer(inv -> {
            UserAccount a = inv.getArgument(0);
            if (a.getUserId() == null) {
                a.setUserId(a.getUser().getId());
            }
            return a;
        });
    }

    private RegisterRequest registerRequest(String email) {
        return RegisterRequest.builder().name("Aisyah Rahman").email(email).password(PASSWORD).age(25).build();
    }

    private UserAccount storedAccount(boolean active) {
        User user = User.builder().id(42).name("Aisyah Rahman").email("aisyah@example.com").build();
        return UserAccount.builder().userId(42).user(user).email("aisyah@example.com")
                .passwordHash(passwordEncoder.encode(PASSWORD)).role(Role.CUSTOMER).active(active).build();
    }

    @Test
    void register_createsCustomerWithBcryptHashAndNormalisedEmail() {
        UserAccountResponse response = authService.register(registerRequest("  Aisyah@Example.COM "));

        ArgumentCaptor<UserAccount> saved = ArgumentCaptor.forClass(UserAccount.class);
        verify(userAccountRepository).save(saved.capture());
        UserAccount account = saved.getValue();
        assertThat(account.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(account.getEmail()).isEqualTo("aisyah@example.com");
        assertThat(account.getPasswordHash()).isNotEqualTo(PASSWORD).startsWith("$2a$");
        assertThat(passwordEncoder.matches(PASSWORD, account.getPasswordHash())).isTrue();

        assertThat(response.getUserId()).isEqualTo(42);
        assertThat(response.getRole()).isEqualTo(Role.CUSTOMER);
        verify(loyaltyAccountRepository).save(argThat(a -> a.getUserId() == 42 && a.getPointsBalance() == 0));
        assertThat(audit.has(42, null, AuditAction.ACCOUNT_REGISTERED, null)).isTrue();
    }

    @Test
    void register_rejectsDuplicateModule5Email() {
        when(userAccountRepository.existsByEmail("aisyah@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(registerRequest("AISYAH@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasFieldOrPropertyWithValue("errorCode", "EMAIL_ALREADY_REGISTERED");
        verify(userRepository, never()).save(any());
    }

    @Test
    void register_rejectsEmailAlreadyUsedByUpstreamProfile() {
        when(userAccountRepository.existsUpstreamUserWithEmail("bingkun@um.edu.my")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(registerRequest("bingkun@um.edu.my")))
                .isInstanceOf(DuplicateResourceException.class);
        verify(userAccountRepository, never()).save(any());
    }

    @Test
    void login_withValidCredentials_issuesVerifiableJwtWithoutSensitiveClaims() {
        when(userAccountRepository.findByEmail("aisyah@example.com")).thenReturn(Optional.of(storedAccount(true)));

        AuthResponse response = authService.login("Aisyah@example.com", PASSWORD);

        assertThat(response.getTokenType()).isEqualTo("Bearer");
        assertThat(response.getRole()).isEqualTo(Role.CUSTOMER);
        Jwt jwt = jwtDecoder.decode(response.getAccessToken());
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(jwt.getClaims()).doesNotContainKeys("password", "passwordHash", "email");
        assertThat(audit.has(42, null, AuditAction.LOGIN_SUCCEEDED, null)).isTrue();
    }

    @Test
    void login_withWrongPassword_failsGenericallyAndIsAudited() {
        when(userAccountRepository.findByEmail("aisyah@example.com")).thenReturn(Optional.of(storedAccount(true)));

        assertThatThrownBy(() -> authService.login("aisyah@example.com", "WrongPass1"))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password.");
        assertThat(audit.has(42, null, AuditAction.LOGIN_FAILED, null)).isTrue();
    }

    @Test
    void login_withUnknownEmail_givesSameGenericMessage() {
        when(userAccountRepository.findByEmail(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login("nobody@example.com", PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password.");
    }

    @Test
    void login_withDeactivatedAccount_isRefusedAndAudited() {
        when(userAccountRepository.findByEmail("aisyah@example.com")).thenReturn(Optional.of(storedAccount(false)));

        assertThatThrownBy(() -> authService.login("aisyah@example.com", PASSWORD))
                .isInstanceOf(AccountDeactivatedException.class)
                .hasFieldOrPropertyWithValue("errorCode", "ACCOUNT_DEACTIVATED");
        assertThat(audit.has(42, null, AuditAction.LOGIN_BLOCKED_INACTIVE, null)).isTrue();
    }

    @Test
    void registerRequest_toStringNeverRevealsPassword() {
        assertThat(registerRequest("a@b.com").toString()).doesNotContain(PASSWORD).contains("[PROTECTED]");
    }
}
