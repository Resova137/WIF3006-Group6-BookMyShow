package com.example.bookmyshow.module5;

import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module5.dto.UserAccountResponse;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.exception.InvalidStateTransitionException;
import com.example.bookmyshow.module5.exception.Module5Exception;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.example.bookmyshow.module5.service.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unit tests for M5.2 role management / RBAC checks and M5.5 deactivation, reactivation and audit logging. */
class UserAccountServiceTest {

    private static final int ADMIN_ID = 1;
    private static final int CUSTOMER_ID = 5;

    private UserAccountRepository userAccountRepository;
    private RecordingAuditLog audit;
    private UserAccountService service;
    private UserAccount customer;
    private UserAccount admin;

    @BeforeEach
    void setUp() {
        userAccountRepository = mock(UserAccountRepository.class);

        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneId.of("UTC"));
        audit = new RecordingAuditLog(clock);
        service = new UserAccountService(userAccountRepository, mock(UserRepository.class), audit.service, clock);

        customer = account(CUSTOMER_ID, Role.CUSTOMER, true);
        admin = account(ADMIN_ID, Role.ADMIN, true);
        when(userAccountRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(customer));
        when(userAccountRepository.findById(ADMIN_ID)).thenReturn(Optional.of(admin));
        when(userAccountRepository.save(any(UserAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userAccountRepository.countByRoleAndActiveTrue(Role.ADMIN)).thenReturn(1L);
    }

    private static UserAccount account(int id, Role role, boolean active) {
        User user = User.builder().id(id).name("User " + id).email("u" + id + "@example.com").build();
        return UserAccount.builder().userId(id).user(user).email(user.getEmail())
                .passwordHash("$2a$10$hash").role(role).active(active).build();
    }

    @Test
    void deactivate_activeAccount_flipsFlagKeepsRecordAndAudits() {
        UserAccountResponse response = service.setActive(CUSTOMER_ID, false, "Chargeback investigation", ADMIN_ID);

        assertThat(response.isActive()).isFalse();
        assertThat(response.getDeactivatedAt()).isNotNull();
        verify(userAccountRepository, never()).delete(any());
        assertThat(audit.has(CUSTOMER_ID, ADMIN_ID, AuditAction.ACCOUNT_DEACTIVATED, "Chargeback investigation")).isTrue();
    }

    @Test
    void deactivate_alreadyInactiveAccount_isInvalidTransition() {
        customer.setActive(false);

        assertThatThrownBy(() -> service.setActive(CUSTOMER_ID, false, "again", ADMIN_ID))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasFieldOrPropertyWithValue("errorCode", "ACCOUNT_ALREADY_INACTIVE");
        assertThat(audit.saved).isEmpty();
    }

    @Test
    void reactivate_inactiveAccount_restoresAccessAndAudits() {
        customer.setActive(false);

        UserAccountResponse response = service.setActive(CUSTOMER_ID, true, "Investigation closed", ADMIN_ID);

        assertThat(response.isActive()).isTrue();
        assertThat(response.getDeactivatedAt()).isNull();
        assertThat(audit.has(CUSTOMER_ID, ADMIN_ID, AuditAction.ACCOUNT_REACTIVATED, "Investigation closed")).isTrue();
    }

    @Test
    void reactivate_activeAccount_isInvalidTransition() {
        assertThatThrownBy(() -> service.setActive(CUSTOMER_ID, true, "noop", ADMIN_ID))
                .hasFieldOrPropertyWithValue("errorCode", "ACCOUNT_ALREADY_ACTIVE");
    }

    @Test
    void statusChange_requiresReason() {
        assertThatThrownBy(() -> service.setActive(CUSTOMER_ID, false, "  ", ADMIN_ID))
                .isInstanceOf(Module5Exception.class)
                .hasFieldOrPropertyWithValue("errorCode", "REASON_REQUIRED");
    }

    @Test
    void admin_cannotDeactivateSelf_orLastAdmin() {
        assertThatThrownBy(() -> service.setActive(ADMIN_ID, false, "leaving", ADMIN_ID))
                .hasFieldOrPropertyWithValue("errorCode", "SELF_DEACTIVATION");
        assertThatThrownBy(() -> service.setActive(ADMIN_ID, false, "peer request", null))
                .hasFieldOrPropertyWithValue("errorCode", "LAST_ADMIN");
    }

    @Test
    void changeRole_promotesCustomerAndAudits() {
        UserAccountResponse response = service.changeRole(CUSTOMER_ID, Role.CINEMA_STAFF, ADMIN_ID);

        assertThat(response.getRole()).isEqualTo(Role.CINEMA_STAFF);
        assertThat(audit.has(CUSTOMER_ID, ADMIN_ID, AuditAction.ROLE_CHANGED, "CUSTOMER -> CINEMA_STAFF")).isTrue();
    }

    @Test
    void changeRole_blocksSelfChangeAndLastAdminDemotion() {
        assertThatThrownBy(() -> service.changeRole(ADMIN_ID, Role.CUSTOMER, ADMIN_ID))
                .hasFieldOrPropertyWithValue("errorCode", "SELF_ROLE_CHANGE");
        assertThatThrownBy(() -> service.changeRole(ADMIN_ID, Role.CUSTOMER, 99))
                .hasFieldOrPropertyWithValue("errorCode", "LAST_ADMIN");
    }

    @Test
    void hasRole_appliesHierarchyAliasAndActiveStatus() {
        assertThat(service.hasRole(ADMIN_ID, "CINEMA_STAFF")).isTrue();
        assertThat(service.hasRole(ADMIN_ID, "customer")).isTrue();
        assertThat(service.hasRole(CUSTOMER_ID, "STAFF")).isFalse();
        assertThat(service.hasRole(CUSTOMER_ID, "ROLE_CUSTOMER")).isTrue();
        assertThat(service.hasRole(CUSTOMER_ID, "SUPERUSER")).isFalse();
        assertThat(service.hasRole(999, "CUSTOMER")).isFalse();

        customer.setActive(false);
        assertThat(service.hasRole(CUSTOMER_ID, "CUSTOMER")).isFalse();
    }
}
