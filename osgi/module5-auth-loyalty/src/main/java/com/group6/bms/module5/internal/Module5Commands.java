package com.group6.bms.module5.internal;

import com.group6.bms.module5.internal.AccountService.Account;
import com.group6.bms.module5.internal.AccountService.Login;
import com.group6.bms.module5.internal.LoyaltyService.Accrual;
import com.group6.bms.module5.internal.LoyaltyService.Membership;
import com.group6.bms.module5.internal.LoyaltyService.Redemption;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import java.io.Console;
import java.util.List;

/**
 * Apache Felix Gogo commands for Module 5, scope "m5". Type m5:help for the list.
 * m5:login keeps the JWT in this component for later commands. Passwords, hashes and tokens are never printed.
 */
@Component(
        service = Module5Commands.class,
        immediate = true,
        property = {
                "osgi.command.scope=m5",
                "osgi.command.function=help",
                "osgi.command.function=status",
                "osgi.command.function=register",
                "osgi.command.function=login",
                "osgi.command.function=logout",
                "osgi.command.function=whoami",
                "osgi.command.function=roles",
                "osgi.command.function=users",
                "osgi.command.function=user",
                "osgi.command.function=setrole",
                "osgi.command.function=deactivate",
                "osgi.command.function=reactivate",
                "osgi.command.function=audit",
                "osgi.command.function=balance",
                "osgi.command.function=membership",
                "osgi.command.function=history",
                "osgi.command.function=accrue",
                "osgi.command.function=redeem"
        }
)
public class Module5Commands {

    private volatile Module5Operations operations;
    /** Token of the user logged in at this shell; null when nobody is. */
    private volatile String token;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindOperations")
    protected void bindOperations(Module5Operations service) {
        this.operations = service;
    }

    protected void unbindOperations(Module5Operations service) {
        if (this.operations == service) {
            this.operations = null;
        }
    }

    @Activate
    protected void activate() {
        System.out.println("[OSGi Module 5] Gogo commands registered under scope 'm5' (type m5:help)");
    }

    public void help() {
        System.out.println("""
                Module 5 commands (Sanchay A/L Ravindran). [login] = log in first, [staff] / [admin] = role needed
                  m5:status                                        service status and loyalty rules
                M5.1  m5:register "<name>" <email> [password]      new CUSTOMER account
                      m5:login <email> [password]                  log in at this shell
                                                                   (leave the password out to type it hidden)
                      m5:logout
                      m5:whoami                                    [login] my account
                M5.2  m5:roles                                     what each role may do
                      m5:users                                     [staff] all accounts
                      m5:user <userId>                             [login] one account (your own, or any for staff)
                      m5:setrole <userId> <ADMIN|CINEMA_STAFF|CUSTOMER>   [admin]
                M5.3  m5:membership [userId]                       [login] tier and points to the next tier
                      m5:history [userId]                          [login] points earned and redeemed
                      m5:accrue <userId> <bookingRef>              [staff] award points for a confirmed booking
                M5.4  m5:balance [userId]                          [login] points balance and its RM value
                      m5:redeem <points> <requestId>               [login] redeem my points (a request id works once)
                M5.5  m5:deactivate <userId> "<reason>"            [admin]
                      m5:reactivate <userId> "<reason>"            [admin]
                      m5:audit <userId>                            [admin] account activity log""");
    }

    public void status() {
        run(ops -> {
            LoyaltyPolicy p = ops.policy();
            System.out.println("[ONLINE] Module 5 AuthLoyaltyService | Module 4 bookings="
                    + (ops.bookingServiceBound() ? "BOUND" : "UNAVAILABLE") + " | logged in=" + (token != null ? "yes" : "no"));
            System.out.printf("  Earn %d point(s) per RM1 | SILVER at %d, GOLD at %d lifetime points%n",
                    p.pointsPerRinggit(), p.silverThreshold(), p.goldThreshold());
            System.out.printf("  %d points = RM1.00 | minimum %d, multiples of %d%n",
                    p.pointsPerRinggitDiscount(), p.minRedeemPoints(), p.redeemBlockSize());
        });
    }

    // ---------------------------------------------------------------- M5.1

    /** Asks for the password without showing it. */
    public void register(String name, String email) {
        run(ops -> register(name, email, askPassword()));
    }

    public void register(String name, String email, String password) {
        run(ops -> {
            Account a = ops.register(name, email, password);
            System.out.println("[REGISTERED] userId=" + a.userId() + " | " + a.email() + " | role=" + a.role() + " | tier=BRONZE");
        });
    }

    /** Asks for the password without showing it. */
    public void login(String email) {
        run(ops -> login(email, askPassword()));
    }

    public void login(String email, String password) {
        run(ops -> {
            token = null;
            Login login = ops.login(email, password);
            token = login.accessToken();
            System.out.println("[LOGGED IN] userId=" + login.account().userId() + " | role=" + login.account().role()
                    + " | JWT expires at " + login.expiresAt());
        });
    }

    public void logout() {
        token = null;
        System.out.println("[LOGGED OUT]");
    }

    public void whoami() {
        run(ops -> print(ops.profile(session())));
    }

    // ---------------------------------------------------------------- M5.2

    public void roles() {
        System.out.println("""
                CUSTOMER      own profile, balance, membership, history and redemption
                CINEMA_STAFF  everything above for any user, list accounts, award points for a booking
                ADMIN         everything above, change roles, deactivate/reactivate accounts, read audit logs""");
    }

    public void users() {
        run(ops -> ops.listAccounts(session()).forEach(Module5Commands::print));
    }

    public void user(int userId) {
        run(ops -> print(ops.account(session(), userId)));
    }

    public void setrole(int userId, String role) {
        run(ops -> {
            Account a = ops.changeRole(session(), userId, role);
            System.out.println("[ROLE CHANGED] userId=" + a.userId() + " is now " + a.role());
        });
    }

    // ---------------------------------------------------------------- M5.5

    public void deactivate(int userId, String reason) {
        setActive(userId, false, reason);
    }

    public void reactivate(int userId, String reason) {
        setActive(userId, true, reason);
    }

    private void setActive(int userId, boolean active, String reason) {
        run(ops -> {
            Account a = ops.setActive(session(), userId, active, reason);
            System.out.println("[" + (a.active() ? "REACTIVATED" : "DEACTIVATED") + "] userId=" + a.userId());
        });
    }

    public void audit(int userId) {
        run(ops -> {
            List<AuditLog.Entry> entries = ops.auditLog(session(), userId);
            entries.forEach(e -> System.out.printf("%s | %-22s | by %s | %s%n", e.createdAt(), e.action(),
                    e.actorUserId() == null ? "system/self" : "user " + e.actorUserId(), e.details()));
        });
    }

    // ---------------------------------------------------------------- M5.3 and M5.4

    public void balance() {
        balance(null);
    }

    public void balance(Integer userId) {
        run(ops -> {
            Membership m = ops.membership(session(), userId);
            System.out.println("userId=" + m.userId() + " | balance=" + m.pointsBalance() + " points | worth RM " + m.redeemableValue());
        });
    }

    public void membership() {
        membership(null);
    }

    public void membership(Integer userId) {
        run(ops -> {
            Membership m = ops.membership(session(), userId);
            System.out.println("userId=" + m.userId() + " | tier=" + m.tier() + " | lifetime=" + m.lifetimePoints() + " points | "
                    + (m.nextTier() == null ? "highest tier" : m.pointsToNextTier() + " points to " + m.nextTier()));
        });
    }

    public void history() {
        history(null);
    }

    public void history(Integer userId) {
        run(ops -> {
            List<LoyaltyService.Transaction> rows = ops.history(session(), userId);
            if (rows.isEmpty()) {
                System.out.println("No loyalty transactions yet.");
            }
            rows.forEach(t -> System.out.printf("%s | %-8s | %s%d | balance %d | %s | %s%n", t.createdAt(), t.type(),
                    t.type().equals("REDEEM") ? "-" : "+", t.points(), t.balanceAfter(), t.tierAfter(), t.reference()));
        });
    }

    public void accrue(int userId, String bookingReference) {
        run(ops -> {
            Accrual a = ops.accrue(session(), userId, bookingReference);
            System.out.println("[POINTS AWARDED] userId=" + a.userId() + " | +" + a.pointsEarned() + " | balance=" + a.pointsBalance()
                    + " | tier=" + a.tier() + (a.tierUpgraded() ? " (upgraded from " + a.previousTier() + ")" : ""));
        });
    }

    public void redeem(int points, String requestId) {
        run(ops -> {
            Redemption r = ops.redeem(session(), points, requestId);
            System.out.println("[REDEEMED] -" + r.pointsRedeemed() + " points | discount RM " + r.discountAmount()
                    + " | balance=" + r.remainingBalance() + " | tier=" + r.tier());
        });
    }

    // ---------------------------------------------------------------- helpers

    private interface Action {
        void apply(Module5Operations ops);
    }

    private void run(Action action) {
        Module5Operations ops = this.operations;
        if (ops == null) {
            System.out.println("[DEGRADED] Module 5 is UNAVAILABLE (service not running).");
            return;
        }
        try {
            action.apply(ops);
        } catch (RuntimeException ex) {
            System.out.println("[REFUSED] " + ex.getMessage());
        }
    }

    private static String askPassword() {
        Console console = System.console(); // null when input is piped or Felix runs without a terminal
        char[] typed = console == null ? null : console.readPassword("Password (hidden): ");
        if (typed == null) {
            throw new Module5Exception("NO_CONSOLE", "The password cannot be hidden here. Add it as the last argument instead.");
        }
        return new String(typed);
    }

    private String session() {
        String current = token;
        if (current == null) {
            throw new Module5Exception("NOT_LOGGED_IN", "Use m5:login <email> first.");
        }
        return current;
    }

    private static void print(Account a) {
        System.out.printf("userId=%d | %s | %s | role=%s | %s | last login %s%n", a.userId(), a.name(), a.email(), a.role(),
                a.active() ? "ACTIVE" : "DEACTIVATED", a.lastLoginAt() == null ? "never" : a.lastLoginAt());
    }
}
