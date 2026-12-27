package com.group6.bms.module5.internal;

import com.group6.bms.module5.internal.AuditLog.Action;
import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import static com.group6.bms.module5.internal.Module5Database.query;
import static com.group6.bms.module5.internal.Module5Database.update;

/** M5.1 registration and login, M5.2 roles, M5.5 deactivation, reactivation and audit log. Accounts are never deleted. */
final class AccountService {

    /**
     * Customers get ids 1, 2, 3... The first administrator gets a high id so it does not take id 1, which the
     * Module 4 shell commands (bms:hold) always book for.
     */
    static final int FIRST_ADMIN_ID = 900_001;

    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+");
    private static final Pattern LETTER_AND_DIGIT = Pattern.compile("(?=.*[A-Za-z])(?=.*\\d).+", Pattern.DOTALL);
    private static final int BCRYPT_MAX_BYTES = 72;
    private static final int MAX_REASON = 200;

    /** The password hash is deliberately not part of this record, so it cannot be returned or printed. */
    record Account(int userId, String name, String email, Role role, boolean active, LocalDateTime createdAt,
                   LocalDateTime lastLoginAt, LocalDateTime deactivatedAt) {
    }

    record Login(Account account, String accessToken, Instant expiresAt, long expiresInSeconds) {
        @Override
        public String toString() {
            return "Login[userId=" + account.userId() + ", accessToken=hidden]";
        }
    }

    private final Module5Database db;
    private final JwtTokens tokens;
    private final Clock clock;
    /** Checked when an email is unknown, so the response time does not reveal which emails are registered. */
    private final String dummyHash = BCrypt.hashpw(UUID.randomUUID().toString(), BCrypt.gensalt());
    /** One role or status change at a time, so two administrators cannot remove each other at the same moment. */
    private final ReentrantLock adminLock = new ReentrantLock(true);

    AccountService(Module5Database db, JwtTokens tokens, Clock clock) {
        this.db = db;
        this.tokens = tokens;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- M5.1 registration and login

    /** There is no role parameter on purpose: registering always creates a CUSTOMER. */
    Account register(String name, String email, String password) {
        return create(null, name, email, password, Role.CUSTOMER, "Self-registration as CUSTOMER");
    }

    /** Creates the first administrator, or returns null if an account with this email already exists. */
    Account createFirstAdmin(String email, String password) {
        String clean = normaliseEmail(email);
        boolean exists = !db.transaction(conn ->
                query(conn, "SELECT 1 FROM m5_users WHERE email = ? OR user_id = ?", rs -> 1, clean, FIRST_ADMIN_ID)).isEmpty();
        return exists ? null : create(FIRST_ADMIN_ID, "System Administrator", clean, password, Role.ADMIN,
                "First administrator created from environment settings");
    }

    private Account create(Integer fixedId, String rawName, String rawEmail, String password, Role role, String auditText) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.length() > 60) {
            throw new Module5Exception("INVALID_REQUEST", "name must be 1 to 60 characters.");
        }
        String email = normaliseEmail(rawEmail);
        if (email.length() > 120 || !EMAIL.matcher(email).matches()) {
            throw new Module5Exception("INVALID_REQUEST", "email must be a valid email address of at most 120 characters.");
        }
        validatePassword(password);
        String hash = BCrypt.hashpw(password, BCrypt.gensalt());
        return db.transaction(conn -> {
            if (!query(conn, "SELECT 1 FROM m5_users WHERE email = ?", rs -> 1, email).isEmpty()) {
                throw emailTaken();
            }
            LocalDateTime now = now();
            try {
                if (fixedId == null) {
                    update(conn, "INSERT INTO m5_users (name, email, password_hash, role, active, created_at) "
                            + "VALUES (?, ?, ?, ?, TRUE, ?)", name, email, hash, role.name(), now);
                } else {
                    update(conn, "INSERT INTO m5_users (user_id, name, email, password_hash, role, active, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, TRUE, ?)", fixedId, name, email, hash, role.name(), now);
                }
            } catch (SQLException ex) {
                // Two registrations with the same email at the same time: the unique constraint stops the second
                if (Module5Database.isDuplicate(ex)) {
                    throw emailTaken();
                }
                throw ex;
            }
            int userId = query(conn, "SELECT user_id FROM m5_users WHERE email = ?", rs -> rs.getInt(1), email).get(0);
            LoyaltyService.openAccount(conn, userId, now);
            AuditLog.record(conn, userId, null, Action.ACCOUNT_REGISTERED, auditText, now);
            return find(conn, userId);
        });
    }

    /** Wrong email and wrong password give the same message. Failed attempts on a known account are audited. */
    Login login(String rawEmail, String rawPassword) {
        String email = normaliseEmail(rawEmail);
        String password = rawPassword == null ? "" : rawPassword;
        record Stored(int userId, String hash) {
        }
        List<Stored> found = db.transaction(conn -> query(conn, "SELECT user_id, password_hash FROM m5_users WHERE email = ?",
                rs -> new Stored(rs.getInt(1), rs.getString(2)), email));
        boolean matches = BCrypt.checkpw(password, found.isEmpty() ? dummyHash : found.get(0).hash());
        if (found.isEmpty()) {
            throw badCredentials();
        }
        int userId = found.get(0).userId();
        // BCrypt ignores everything after 72 bytes, so a longer input must not count as a match
        if (!matches || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            audit(userId, Action.LOGIN_FAILED, "Incorrect password");
            throw badCredentials();
        }
        Account account = db.transaction(conn -> {
            Account current = find(conn, userId);
            if (current.active()) {
                update(conn, "UPDATE m5_users SET last_login_at = ? WHERE user_id = ?", now(), userId);
                AuditLog.record(conn, userId, null, Action.LOGIN_SUCCEEDED, "JWT issued", now());
            } else {
                AuditLog.record(conn, userId, null, Action.LOGIN_BLOCKED_INACTIVE, "Login refused: account is deactivated", now());
            }
            return find(conn, userId);
        });
        if (!account.active()) {
            throw new Module5Exception("ACCOUNT_DEACTIVATED", "This account has been deactivated. Please contact an administrator.");
        }
        JwtTokens.Issued token = tokens.issue(userId, account.role());
        return new Login(account, token.value(), token.expiresAt(), token.ttlSeconds());
    }

    /** Checks the token, then loads the account, so role changes and deactivation apply to tokens already issued. */
    Account authenticate(String token) {
        int userId = tokens.verify(token);
        return db.transaction(conn -> query(conn, "SELECT * FROM m5_users WHERE user_id = ? AND active", AccountService::toAccount, userId))
                .stream().findFirst()
                .orElseThrow(() -> new Module5Exception("INVALID_TOKEN", "This account is not available. Please log in again."));
    }

    // ---------------------------------------------------------------- M5.2 roles

    /** Answers false for unknown users, deactivated users and unknown role names. */
    boolean hasRole(int userId, String requiredRole) {
        Role required;
        try {
            required = Role.parse(requiredRole);
        } catch (Module5Exception ex) {
            return false;
        }
        return db.transaction(conn -> query(conn, "SELECT * FROM m5_users WHERE user_id = ?", AccountService::toAccount, userId))
                .stream().anyMatch(a -> a.active() && a.role().includes(required));
    }

    List<Account> list() {
        return db.transaction(conn -> query(conn, "SELECT * FROM m5_users ORDER BY user_id", AccountService::toAccount));
    }

    Account get(int userId) {
        return db.transaction(conn -> find(conn, userId));
    }

    Account changeRole(int targetUserId, Role newRole, int actorUserId) {
        return adminChange(actorUserId, conn -> {
            Account target = find(conn, targetUserId);
            if (actorUserId == targetUserId) {
                throw new Module5Exception("SELF_ROLE_CHANGE", "Administrators cannot change their own role.");
            }
            if (target.role() == newRole) {
                throw new Module5Exception("ROLE_UNCHANGED", "User " + targetUserId + " already has role " + newRole + ".");
            }
            requireAnotherAdmin(conn, target, "demoted");
            update(conn, "UPDATE m5_users SET role = ? WHERE user_id = ?", newRole.name(), targetUserId);
            AuditLog.record(conn, targetUserId, actorUserId, Action.ROLE_CHANGED, target.role() + " -> " + newRole, now());
            return find(conn, targetUserId);
        });
    }

    // ---------------------------------------------------------------- M5.5 account status and audit log

    /** @param actorUserId the administrator, or null when another module makes the request through the shared service */
    Account setActive(int targetUserId, boolean active, String rawReason, Integer actorUserId) {
        String reason = rawReason == null ? "" : rawReason.trim();
        if (reason.isEmpty()) {
            throw new Module5Exception("REASON_REQUIRED", "A reason is required for account status changes.");
        }
        String savedReason = reason.length() > MAX_REASON ? reason.substring(0, MAX_REASON) : reason;
        return adminChange(actorUserId, conn -> {
            Account target = find(conn, targetUserId);
            if (target.active() == active) {
                throw new Module5Exception(active ? "ACCOUNT_ALREADY_ACTIVE" : "ACCOUNT_ALREADY_INACTIVE",
                        "User " + targetUserId + " is already " + (active ? "active" : "inactive") + ".");
            }
            if (!active) {
                if (actorUserId != null && actorUserId == targetUserId) {
                    throw new Module5Exception("SELF_DEACTIVATION", "Administrators cannot deactivate their own account.");
                }
                requireAnotherAdmin(conn, target, "deactivated");
            }
            update(conn, "UPDATE m5_users SET active = ?, deactivated_at = ? WHERE user_id = ?",
                    active, active ? null : now(), targetUserId);
            AuditLog.record(conn, targetUserId, actorUserId,
                    active ? Action.ACCOUNT_REACTIVATED : Action.ACCOUNT_DEACTIVATED, savedReason, now());
            return find(conn, targetUserId);
        });
    }

    List<AuditLog.Entry> auditLog(int userId) {
        return db.transaction(conn -> {
            find(conn, userId);
            return AuditLog.findForUser(conn, userId);
        });
    }

    // ---------------------------------------------------------------- helpers

    /** Runs under the lock and checks again that the actor is still an administrator. */
    private Account adminChange(Integer actorUserId, Module5Database.Work<Account> change) {
        adminLock.lock();
        try {
            return db.transaction(conn -> {
                if (actorUserId != null) {
                    Account actor = find(conn, actorUserId);
                    if (!actor.active() || actor.role() != Role.ADMIN) {
                        throw new Module5Exception("ACCESS_DENIED", "Only an administrator can do this.");
                    }
                }
                return change.run(conn);
            });
        } finally {
            adminLock.unlock();
        }
    }

    private static void requireAnotherAdmin(Connection conn, Account target, String verb) throws SQLException {
        if (target.role() != Role.ADMIN || !target.active()) {
            return;
        }
        int admins = query(conn, "SELECT COUNT(*) FROM m5_users WHERE role = 'ADMIN' AND active", rs -> rs.getInt(1)).get(0);
        if (admins <= 1) {
            throw new Module5Exception("LAST_ADMIN", "The last active administrator cannot be " + verb + ".");
        }
    }

    static Account find(Connection conn, int userId) throws SQLException {
        return query(conn, "SELECT * FROM m5_users WHERE user_id = ?", AccountService::toAccount, userId)
                .stream().findFirst()
                .orElseThrow(() -> new Module5Exception("USER_NOT_FOUND", "No Module 5 account found for user " + userId + "."));
    }

    private static Account toAccount(ResultSet rs) throws SQLException {
        return new Account(rs.getInt("user_id"), rs.getString("name"), rs.getString("email"),
                Role.valueOf(rs.getString("role")), rs.getBoolean("active"),
                rs.getObject("created_at", LocalDateTime.class), rs.getObject("last_login_at", LocalDateTime.class),
                rs.getObject("deactivated_at", LocalDateTime.class));
    }

    private void audit(int userId, Action action, String details) {
        db.transaction(conn -> {
            AuditLog.record(conn, userId, null, action, details, now());
            return null;
        });
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 8
                || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new Module5Exception("INVALID_PASSWORD", "password must be 8 to 72 characters.");
        }
        if (!LETTER_AND_DIGIT.matcher(password).matches()) {
            throw new Module5Exception("INVALID_PASSWORD", "password must contain at least one letter and one digit.");
        }
    }

    private static String normaliseEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static Module5Exception emailTaken() {
        return new Module5Exception("EMAIL_ALREADY_REGISTERED", "An account with this email already exists.");
    }

    private static Module5Exception badCredentials() {
        return new Module5Exception("INVALID_CREDENTIALS", "Invalid email or password.");
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
