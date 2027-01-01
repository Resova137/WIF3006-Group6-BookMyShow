package com.group6.bms.module5.internal;

import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.module5.internal.AccountService.Account;
import com.group6.bms.module5.internal.AccountService.Login;
import com.group6.bms.module5.internal.LoyaltyService.Accrual;
import com.group6.bms.module5.internal.LoyaltyService.Membership;
import com.group6.bms.module5.internal.LoyaltyService.Redemption;
import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Core Module 5 component, private to this bundle: opens the database and checks permissions (RBAC).
 * Methods that take a token belong to a logged-in user; each one checks the token and the stored role first.
 * Other bundles use Module 5 only through {@link AuthLoyaltyServiceImpl}.
 */
@Component(
        service = Module5Operations.class,
        configurationPid = Module5Operations.PID,
        configurationPolicy = ConfigurationPolicy.OPTIONAL,
        immediate = true
)
public class Module5Operations {

    static final String PID = "com.group6.bms.module5.auth";
    static final String DEFAULT_DATA_DIR = "bms-data";

    private volatile BookingLifecycleService bookingService;
    private Module5Database db;
    private AccountService accounts;
    private LoyaltyService loyalty;
    /** Settles leftover redemptions in the background, because it may have to wait for a Module 4 checkout to finish. */
    private volatile ExecutorService settler;

    // ---------------------------------------------------------------- OSGi lifecycle

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindBookingService")
    protected void bindBookingService(BookingLifecycleService service) {
        this.bookingService = service;
        settleInBackground();
    }

    protected void unbindBookingService(BookingLifecycleService service) {
        if (this.bookingService == service) {
            this.bookingService = null;
        }
    }

    /**
     * Secrets are read only from environment variables or framework properties. They are not ConfigAdmin settings,
     * because component properties can be listed by anyone at the Felix shell.
     */
    @Activate
    protected void activate(BundleContext ctx, Map<String, Object> properties) {
        Module5Settings settings = new Module5Settings();
        String dataDir = setting(ctx, "BMS_MODULE5_DATA_DIR", "bms.module5.data.dir", DEFAULT_DATA_DIR);
        settings.jdbcUrl = fileUrl(dataDir);
        settings.jwtSecret = setting(ctx, "BMS_JWT_SECRET", "bms.module5.jwt.secret", "");
        settings.adminEmail = setting(ctx, "BMS_ADMIN_EMAIL", "bms.module5.admin.email", "");
        settings.adminPassword = setting(ctx, "BMS_ADMIN_PASSWORD", "bms.module5.admin.password", "");
        Object ttl = properties.get("jwtTtlSeconds");
        if (ttl != null) {
            settings.jwtTtlSeconds = Long.parseLong(ttl.toString().trim());
        }
        open(settings);
        modified(properties);
        settler = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "osgi-module5-settle-redemptions");
            t.setDaemon(true);
            return t;
        });
        settleInBackground();
        System.out.println("[OSGi Module 5] Activated authentication, RBAC and loyalty (data folder: "
                + Path.of(dataDir).toAbsolutePath().normalize() + ")");
    }

    /** Loyalty rules can change while running; a bad value is ignored and the old rules stay. */
    @Modified
    protected void modified(Map<String, Object> properties) {
        try {
            loyalty.setPolicy(LoyaltyPolicy.DEFAULT.with(properties));
        } catch (IllegalArgumentException ex) {
            System.err.println("[OSGi Module 5] Loyalty settings ignored: " + ex.getMessage());
        }
    }

    @Deactivate
    protected void deactivate() {
        if (settler != null) {
            settler.shutdown(); // not shutdownNow(): an interrupt during a write can make H2 close the file
            try {
                settler.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        db.close();
        System.out.println("[OSGi Module 5] Deactivated (bundle stopped); data is saved on disk.");
    }

    /** Also used directly by unit tests, which run without Felix. */
    void open(Module5Settings settings) {
        JwtTokens tokens = new JwtTokens(settings.jwtSecret, settings.jwtTtlSeconds, settings.clock);
        db = new Module5Database(settings.jdbcUrl);
        accounts = new AccountService(db, tokens, settings.clock);
        loyalty = new LoyaltyService(db, () -> {
            BookingLifecycleService m4 = this.bookingService;
            return m4 == null ? null : m4.listBookings();
        }, LoyaltyPolicy.DEFAULT, settings.clock);
        try {
            createFirstAdmin(settings);
        } catch (RuntimeException ex) {
            db.close(); // otherwise the file stays locked and the next start fails too
            throw ex;
        }
    }

    private void settleInBackground() {
        ExecutorService current = settler;
        if (current == null) {
            return; // not active yet; activate() starts it
        }
        try {
            current.execute(() -> {
                try {
                    settlePendingRedemptions();
                } catch (RuntimeException ex) {
                    if (!current.isShutdown()) {
                        System.err.println("[OSGi Module 5] Unfinished redemptions not settled yet: " + ex.getMessage());
                    }
                }
            });
        } catch (RejectedExecutionException ex) {
            // Module 5 is stopping; the redemptions stay PENDING and are settled at the next start
        }
    }

    /**
     * Finishes redemptions that Module 4 neither confirmed nor reversed, because a bundle or the whole process stopped
     * in the middle of a checkout. If the booking exists the points are spent, otherwise they go back to the customer.
     */
    void settlePendingRedemptions() {
        for (LoyaltyService.Pending p : loyalty.pendingCheckoutRedemptions()) {
            BookingLifecycleService m4 = this.bookingService;
            if (m4 == null) {
                return;
            }
            boolean booked = p.newestForHold() && isBookedWithPoints(m4, p.holdToken());
            try {
                if (booked) {
                    loyalty.confirmCheckoutRedemption(p.reference());
                } else if (!loyalty.reverseCheckoutRedemption(p.userId(), p.reference())) {
                    continue; // Module 4 settled it in the meantime
                }
            } catch (Module5Exception ex) {
                continue; // Module 4 reversed it in the meantime; still settle the others
            }
            System.out.println("[OSGi Module 5] Unfinished redemption " + p.reference() + " of userId=" + p.userId()
                    + (booked ? " confirmed: the booking exists." : " reversed: there is no booking, points returned."));
        }
    }

    private static boolean isBookedWithPoints(BookingLifecycleService m4, String holdToken) {
        try {
            // Waits for Module 4's booking lock, so a checkout that is still running finishes before we look
            m4.getSeatHold(holdToken);
        } catch (IllegalArgumentException ex) {
            // Unknown hold: Module 4 keeps holds and bookings in memory, so they were lost with the last process
            return false;
        }
        return m4.listBookings().stream().anyMatch(b -> holdToken.equals(b.holdToken()) && b.pointsRedeemed() > 0);
    }

    private void createFirstAdmin(Module5Settings settings) {
        if (settings.adminEmail.isBlank() || settings.adminPassword.isBlank()) {
            System.out.println("[OSGi Module 5] No first administrator configured (set BMS_ADMIN_EMAIL and BMS_ADMIN_PASSWORD).");
            return;
        }
        try {
            Account admin = accounts.createFirstAdmin(settings.adminEmail, settings.adminPassword);
            System.out.println(admin == null
                    ? "[OSGi Module 5] First administrator not created: that account already exists."
                    : "[OSGi Module 5] First administrator created with userId=" + admin.userId());
        } catch (Module5Exception ex) {
            System.err.println("[OSGi Module 5] First administrator not created: " + ex.getMessage());
        }
    }

    private static String setting(BundleContext ctx, String envName, String propertyName, String fallback) {
        String value = ctx.getProperty(propertyName); // framework property, then system property
        if (value == null || value.isBlank()) {
            value = System.getenv(envName);
        }
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * WRITE_DELAY=0 saves each commit straight away, so a crash does not lose recent points or audit records.
     * TRACE_LEVEL_FILE=0 stops H2 writing a log file next to the data that could contain emails or hashes.
     */
    static String fileUrl(String dataDir) {
        String path = Path.of(dataDir).toAbsolutePath().normalize().resolve("module5").toString().replace('\\', '/');
        if (path.contains(";")) {
            throw new IllegalStateException("The Module 5 data folder must not contain ';'.");
        }
        return "jdbc:h2:file:" + path + ";WRITE_DELAY=0;LOCK_TIMEOUT=10000;TRACE_LEVEL_FILE=0";
    }

    // ---------------------------------------------------------------- open to everyone

    Account register(String name, String email, String password) {
        return accounts.register(name, email, password);
    }

    Login login(String email, String password) {
        return accounts.login(email, password);
    }

    LoyaltyPolicy policy() {
        return loyalty.policy();
    }

    boolean bookingServiceBound() {
        return bookingService != null;
    }

    // ---------------------------------------------------------------- logged-in users

    Account profile(String token) {
        return accounts.authenticate(token);
    }

    Account account(String token, int userId) {
        return accounts.get(ownOrStaff(token, userId));
    }

    Membership membership(String token, Integer userId) {
        return loyalty.membership(ownOrStaff(token, userId));
    }

    List<LoyaltyService.Transaction> history(String token, Integer userId) {
        return loyalty.history(ownOrStaff(token, userId));
    }

    /** Customers redeem only their own points. */
    Redemption redeem(String token, int points, String requestId) {
        return loyalty.redeemForCustomer(accounts.authenticate(token).userId(), points, requestId);
    }

    // ---------------------------------------------------------------- cinema staff and administrators

    List<Account> listAccounts(String token) {
        require(token, Role.CINEMA_STAFF);
        return accounts.list();
    }

    Accrual accrue(String token, int userId, String bookingReference) {
        return loyalty.accrueForBooking(userId, bookingReference, require(token, Role.CINEMA_STAFF).userId());
    }

    // ---------------------------------------------------------------- administrators only

    Account changeRole(String token, int userId, String role) {
        Account admin = require(token, Role.ADMIN);
        return accounts.changeRole(userId, Role.parse(role), admin.userId());
    }

    Account setActive(String token, int userId, boolean active, String reason) {
        return accounts.setActive(userId, active, reason, require(token, Role.ADMIN).userId());
    }

    List<AuditLog.Entry> auditLog(String token, int userId) {
        require(token, Role.ADMIN);
        return accounts.auditLog(userId);
    }

    // ---------------------------------------------------------------- used by AuthLoyaltyServiceImpl for other modules

    AccountService accounts() {
        return accounts;
    }

    LoyaltyService loyalty() {
        return loyalty;
    }

    private Account require(String token, Role required) {
        Account user = accounts.authenticate(token);
        if (!user.role().includes(required)) {
            throw new Module5Exception("ACCESS_DENIED", "This needs role " + required + "; you are " + user.role() + ".");
        }
        return user;
    }

    /** Customers may only see their own data; cinema staff and administrators may name another user. */
    private int ownOrStaff(String token, Integer userId) {
        Account user = accounts.authenticate(token);
        if (userId == null || userId == user.userId()) {
            return user.userId();
        }
        if (!user.role().includes(Role.CINEMA_STAFF)) {
            throw new Module5Exception("ACCESS_DENIED", "Customers may only access their own account.");
        }
        return userId;
    }
}
