package com.example.bookmyshow.module5.bootstrap;

import com.example.bookmyshow.module5.config.Module5Properties;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.exception.Module5Exception;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.example.bookmyshow.module5.service.AuditLogService;
import com.example.bookmyshow.module5.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first ADMIN account from BMS_ADMIN_EMAIL / BMS_ADMIN_PASSWORD when both are set. No credentials
 * are kept in source code, and the password is never logged. Self-registration can only create CUSTOMER
 * accounts, so this is the only way to get the first administrator.
 *
 * <p>Runs on {@link ApplicationReadyEvent}, i.e. after every CommandLineRunner, so Module 4's seeded users keep
 * their expected ids. A misconfiguration is logged and never stops the application.
 */
@Component
public class Module5AdminInitializer {

    private static final Logger log = LoggerFactory.getLogger(Module5AdminInitializer.class);

    private final Module5Properties properties;
    private final UserAccountRepository userAccountRepository;
    private final AuthService authService;
    private final AuditLogService auditLogService;

    public Module5AdminInitializer(Module5Properties properties,
                                   UserAccountRepository userAccountRepository,
                                   AuthService authService,
                                   AuditLogService auditLogService) {
        this.properties = properties;
        this.userAccountRepository = userAccountRepository;
        this.authService = authService;
        this.auditLogService = auditLogService;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void createBootstrapAdmin() {
        Module5Properties.BootstrapAdmin admin = properties.getBootstrapAdmin();
        if (admin.getEmail() == null || admin.getEmail().isBlank()
                || admin.getPassword() == null || admin.getPassword().isBlank()) {
            log.info("Module 5: no bootstrap admin configured (set BMS_ADMIN_EMAIL and BMS_ADMIN_PASSWORD to create one).");
            return;
        }
        String email = AuthService.normaliseEmail(admin.getEmail());
        if (userAccountRepository.existsByEmail(email)) {
            log.info("Module 5: bootstrap admin account already exists.");
            return;
        }
        try {
            UserAccount account = authService.createAccount(admin.getName(), email, admin.getPassword(), null, null, Role.ADMIN);
            auditLogService.record(account.getUserId(), null, AuditAction.ACCOUNT_REGISTERED,
                    "Bootstrap administrator created from environment configuration");
            log.info("Module 5: bootstrap admin account created with userId={}", account.getUserId());
        } catch (Module5Exception ex) {
            log.warn("Module 5: bootstrap admin not created ({}): {}", ex.getErrorCode(), ex.getMessage());
        }
    }
}
