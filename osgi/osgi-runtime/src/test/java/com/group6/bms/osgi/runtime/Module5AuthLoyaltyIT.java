package com.group6.bms.osgi.runtime;

import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import com.group6.bms.api.dto.BookingModels.SeatHoldDto;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import com.group6.bms.api.module5.CheckoutRedemptionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Module 5 (Sanchay A/L Ravindran, 24004588): the real module5-auth-loyalty bundle in Apache Felix with the real
 * Module 2 and Module 4 bundles. Commands are typed into a real Gogo session, as in the live demo.
 */
class Module5AuthLoyaltyIT {

    private static final String MODULE5 = "com.group6.bms.osgi.module5-auth-loyalty";
    private static final String MODULE4 = "com.group6.bms.osgi.module4-booking";
    private static final String MODULE2 = "com.group6.bms.osgi.module2-hall";
    private static final String ADMIN = "admin@it.local";
    private static final String PASSWORD = "Passw0rd1";

    @TempDir(cleanup = CleanupMode.ALWAYS)
    Path folder;

    private Framework framework;
    private BundleContext ctx;
    private Object shell;
    private ByteArrayOutputStream shellOutput;
    private int starts;

    @BeforeEach
    void startFelix() throws Exception {
        framework = launch();
        ctx = framework.getBundleContext();
        openShell();
        await(() -> module5() != null && module4() != null);
        await(() -> sh("m5:status").contains("BOUND"));
    }

    private Framework launch() throws Exception {
        Map<String, String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, folder.resolve("cache" + starts++).toString()); // new cache every start
        config.put(Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA, String.join(",",
                "com.group6.bms.api.dto;version=\"1.0.0\"", "com.group6.bms.api.module1;version=\"1.0.0\"",
                "com.group6.bms.api.module2;version=\"1.0.0\"", "com.group6.bms.api.module3;version=\"1.0.0\"",
                "com.group6.bms.api.module4;version=\"1.0.0\"", "com.group6.bms.api.module5;version=\"1.0.0\""));
        config.put("gosh.args", "--nointeractive");
        config.put("bms.module5.data.dir", folder.resolve("data").toString());
        config.put("bms.module5.jwt.secret", "integration-test-signing-key-0123456789");
        config.put("bms.module5.admin.email", ADMIN);
        config.put("bms.module5.admin.password", PASSWORD);
        Framework felix = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow().newFramework(config);
        felix.start();
        List<Bundle> installed = new ArrayList<>();
        try (var jars = Files.list(bundleDir())) {
            for (Path jar : jars.sorted().toList()) {
                installed.add(felix.getBundleContext().installBundle(jar.toUri().toString()));
            }
        }
        for (Bundle b : installed) {
            b.start();
        }
        return felix;
    }

    @AfterEach
    void stopFelix() throws Exception {
        framework.stop();
        framework.waitForStop(10_000);
    }

    // ---------------------------------------------------------------- bundle and services

    @Test
    void bundleIsEncapsulatedAndItsServiceIsUsedByModules2And4() throws Exception {
        Bundle m5 = bundle(MODULE5);
        assertEquals(Bundle.ACTIVE, m5.getState());
        try (var jars = Files.list(bundleDir());
             JarFile jar = new JarFile(jars.filter(p -> p.getFileName().toString().startsWith("module5-")).findFirst().orElseThrow().toFile())) {
            assertNull(jar.getManifest().getMainAttributes().getValue("Export-Package"), "Module 5 must export nothing");
            String imports = jar.getManifest().getMainAttributes().getValue("Import-Package");
            assertFalse(imports.contains("org.springframework"), imports);
            assertFalse(imports.contains("com.group6.bms.module"), "must not depend on another module's private code: " + imports);
            String xml = new String(jar.getInputStream(jar.getEntry("OSGI-INF/com.group6.bms.module5.internal.Module5Operations.xml"))
                    .readAllBytes(), StandardCharsets.UTF_8);
            String m4Reference = xml.lines().filter(l -> l.contains("<reference")).findFirst().orElseThrow();
            for (String part : List.of("BookingLifecycleService", "0..1", "dynamic", "greedy")) {
                assertTrue(m4Reference.contains(part), m4Reference);
            }
        }
        assertThrows(ClassNotFoundException.class,
                () -> bundle(MODULE4).loadClass("com.group6.bms.module5.internal.AuthLoyaltyServiceImpl"));

        ServiceReference<AuthLoyaltyService> ref = ctx.getServiceReference(AuthLoyaltyService.class);
        assertEquals(m5, ref.getBundle());
        assertEquals(ref, ctx.getServiceReference(CheckoutRedemptionService.class), "one object offers both interfaces");
        List<Bundle> users = Arrays.asList(ref.getUsingBundles());
        assertTrue(users.contains(bundle(MODULE4)) && users.contains(bundle(MODULE2)), "used by " + users);
        for (ServiceReference<?> any : m5.getRegisteredServices()) {
            for (String key : any.getPropertyKeys()) {
                String value = String.valueOf(any.getProperty(key));
                assertFalse(value.contains(PASSWORD) || value.contains("integration-test"), "secret visible in service property " + key);
            }
        }
    }

    @Test
    void shellCommandsEnforceRolesAndHideSecrets() throws Exception {
        StringBuilder all = new StringBuilder();
        all.append(expect("m5:register \"Aina Lee\" aina@it.local " + PASSWORD, "userId=1 "));
        all.append(expect("m5:register Copy AINA@it.local " + PASSWORD, "EMAIL_ALREADY_REGISTERED"));
        all.append(expect("m5:login aina@it.local Wrong1234", "INVALID_CREDENTIALS"));
        all.append(expect("m5:login aina@it.local " + PASSWORD, "role=CUSTOMER"));
        all.append(expect("m5:users", "ACCESS_DENIED"));
        all.append(expect("m5:setrole 1 ADMIN", "ACCESS_DENIED"));
        all.append(expect("m5:membership", "tier=BRONZE"));
        all.append(expect("m5:login " + ADMIN + " " + PASSWORD, "role=ADMIN"));
        int adminId = 900_001;
        all.append(expect("m5:setrole " + adminId + " CUSTOMER", "SELF_ROLE_CHANGE"));
        all.append(expect("m5:deactivate 1 \"Chargeback\"", "[DEACTIVATED]"));
        assertFalse(module5().hasRole(1, "CUSTOMER"));
        all.append(expect("m5:audit 1", "Chargeback"));
        all.append(expect("m5:reactivate 1 Resolved", "[REACTIVATED]"));
        all.append(expect("m5:users", "Aina Lee"));
        for (String secret : List.of(PASSWORD, "Wrong1234", "$2a$", "eyJ")) {
            assertFalse(all.toString().contains(secret), "output contains " + secret);
        }
    }

    @Test
    void module2AsksModule5ForTheStaffRole() throws Exception {
        sh("m5:register Aina aina@it.local " + PASSWORD);
        sh("m5:register Staff staff@it.local " + PASSWORD);
        sh("m5:login " + ADMIN + " " + PASSWORD);
        expect("m5:setrole 2 CINEMA_STAFF", "now CINEMA_STAFF");

        expect("m2:block 1 1A MAINTENANCE", "STAFF_ID_REQUIRED");
        expect("m2:block 1 1A MAINTENANCE 1", "ACCESS_DENIED");
        assertFalse(sh("m2:block 1 1A MAINTENANCE 2").contains("[REFUSED]"));
        expect("m2:seatmap 1", "1AM"); // M = blocked for maintenance
        expect("m5:deactivate 2 Left", "[DEACTIVATED]");
        expect("m2:unblock 1 1A 2", "ACCESS_DENIED");
    }

    // ---------------------------------------------------------------- Module 4 integration

    @Test
    void checkoutAwardsPointsOnceAndRedeemsDuringALaterCheckout() throws Exception {
        customerWithPoints();
        BookingLifecycleService m4 = module4();
        CheckoutReceipt first = m4.listBookings().get(0);
        int earned = floor(first.totalPaid());
        assertEquals(earned, balance());
        assertEquals(1, historyRows("EARN"));
        assertThrows(RuntimeException.class, () -> module5().accrueLoyaltyPoints(1, first.totalPaid()));
        sh("m5:login " + ADMIN + " " + PASSWORD);
        expect("m5:accrue 1 " + first.bookingReference(), "POINTS_ALREADY_ACCRUED");
        assertEquals(earned, balance());

        SeatHoldDto hold = m4.createSeatHold(1, 1, List.of("2A"), 60L);
        CheckoutReceipt second = m4.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 500);
        assertEquals("CONFIRMED", second.status());
        assertEquals(500, second.pointsRedeemed());
        assertEquals(new BigDecimal("5.00"), second.loyaltyDiscountAmount());
        assertEquals(hold.seatSubtotal().subtract(new BigDecimal("5.00")), second.totalPaid());
        int expected = earned - 500 + floor(second.totalPaid());
        assertEquals(expected, balance());

        // Gap 6: cancelling neither takes back earned points nor returns redeemed points
        m4.cancelBooking(second.bookingReference(), "changed plans");
        assertEquals(expected, balance());
        assertEquals(0, historyRows("REVERSAL"));
    }

    @Test
    void failedCheckoutsLeaveThePointsUnchanged() throws Exception {
        customerWithPoints();
        BookingLifecycleService m4 = module4();
        int before = balance();
        int bookingsBefore = m4.listBookings().size();
        String hold = m4.createSeatHold(1, 1, List.of("2A"), 120L).holdToken();

        assertCheckoutFails(hold, "VISA-0000", 500, "SIMULATED_PAYMENT_DECLINED");
        assertCheckoutFails(hold, "VISA-4242", 150, "INVALID_REDEMPTION_POINTS");
        assertCheckoutFails(hold, "VISA-4242", 900_000, "INSUFFICIENT_POINTS");
        assertEquals(before, balance());
        assertEquals(0, historyRows("REDEEM"), "these failures happen before any points are taken");

        // Module 5 takes these points and saves; Module 4 then refuses the checkout, so they must come back
        assertCheckoutFails(hold, "VISA-4242", 10_000, "LOYALTY_DISCOUNT_EXCEEDS_PAYABLE");
        assertEquals(before, balance());
        assertEquals(1, historyRows("REVERSAL"));

        // The same when Module 4's own database refuses the booking at the last step
        module4Sql("ALTER TABLE booking_orders ADD CONSTRAINT it_block CHECK (points_redeemed = 0)");
        assertCheckoutFails(hold, "VISA-4242", 500, "OSGi checkout failed");
        assertEquals(before, balance());
        assertEquals(2, historyRows("REVERSAL"));
        module4Sql("ALTER TABLE booking_orders DROP CONSTRAINT it_block");

        assertEquals(bookingsBefore, m4.listBookings().size());
        assertEquals("ACTIVE", m4.getSeatHold(hold).status());
        CheckoutReceipt ok = m4.checkout(hold, "CARD", "VISA-4242", null, Map.of(), 500);
        assertEquals(before - 500 + floor(ok.totalPaid()), balance());
    }

    @Test
    void failedCheckoutNeverReturnsPointsOfAnEarlierSuccessfulOne() throws Exception {
        customerWithPoints();
        BookingLifecycleService m4 = module4();
        String first = m4.createSeatHold(1, 1, List.of("2A"), 120L).holdToken();
        m4.checkout(first, "CARD", "VISA-4242", null, Map.of(), 500);
        int afterFirst = balance();

        // Same user, same points: two failures, then success on the same hold
        String second = m4.createSeatHold(1, 1, List.of("2B"), 120L).holdToken();
        module4Sql("ALTER TABLE booking_orders ADD CONSTRAINT it_block CHECK (hold_token <> '" + second + "')");
        assertCheckoutFails(second, "VISA-4242", 500, "OSGi checkout failed");
        assertCheckoutFails(second, "VISA-4242", 500, "OSGi checkout failed");
        assertEquals(afterFirst, balance());
        module4Sql("ALTER TABLE booking_orders DROP CONSTRAINT it_block");
        CheckoutReceipt ok = m4.checkout(second, "CARD", "VISA-4242", null, Map.of(), 500);

        assertEquals(afterFirst - 500 + floor(ok.totalPaid()), balance());
        assertEquals(4, historyRows("REDEEM"));
        assertEquals(2, historyRows("REVERSAL"));
    }

    @Test
    void module5StoppedInTheMiddleOfASuccessfulCheckoutKeepsThePointsSpent() throws Exception {
        customerWithPoints();
        int before = balance();
        String hold = module4().createSeatHold(1, 1, List.of("2A"), 120L).holdToken();
        CheckoutReceipt receipt;
        try (Connection blocker = module4Database().getConnection()) {
            Future<CheckoutReceipt> checkout = checkoutBlockedAfterRedeeming(blocker, hold);
            bundle(MODULE5).stop();
            blocker.rollback(); // Module 4 continues and saves the booking, but cannot confirm the points
            receipt = checkout.get(10, TimeUnit.SECONDS);
        }
        assertEquals("CONFIRMED", receipt.status());
        assertEquals(500, receipt.pointsRedeemed());

        restartModule5AndWaitUntilSettled();
        assertEquals(before - 500, balance(), "the booking exists, so the points are spent");
        assertEquals(0, historyRows("REVERSAL"));
    }

    @Test
    void module5StoppedInTheMiddleOfAFailedCheckoutReturnsThePointsLater() throws Exception {
        customerWithPoints();
        int before = balance();
        String hold = module4().createSeatHold(1, 1, List.of("2A"), 120L).holdToken();
        module4Sql("ALTER TABLE booking_orders ADD CONSTRAINT it_block CHECK (points_redeemed = 0)");
        try (Connection blocker = module4Database().getConnection()) {
            Future<CheckoutReceipt> checkout = checkoutBlockedAfterRedeeming(blocker, hold);
            bundle(MODULE5).stop();
            blocker.rollback();
            Throwable cause = assertThrows(ExecutionException.class, () -> checkout.get(10, TimeUnit.SECONDS)).getCause();
            assertTrue(cause.getMessage().contains("OSGi checkout failed"), "the original error must be shown: " + cause);
        }
        assertEquals("ACTIVE", module4().getSeatHold(hold).status());

        restartModule5AndWaitUntilSettled();
        assertEquals(before, balance());
        assertEquals(1, historyRows("REVERSAL"));
    }

    @Test
    void redemptionLeftPendingByAKilledProcessIsReturnedAtTheNextStart() throws Exception {
        customerWithPoints();
        String done = module4().createSeatHold(1, 1, List.of("2A"), 60L).holdToken();
        module4().checkout(done, "CARD", "VISA-4242", null, Map.of(), 300);
        int before = balance();
        // What Module 5 has on disk if the process dies after the points were taken and before the booking was saved
        service(CheckoutRedemptionService.class).redeemForCheckout(1, 500, "HOLD-KILLED", "HOLD-KILLED-1");
        assertEquals(before - 500, balance());

        stopFelix();
        startFelix();

        await(() -> historyRows("REVERSAL") == 1);
        assertEquals(before, balance(), "only the unfinished 500 come back; the 300 of the finished checkout stay spent");
    }

    @Test
    void twoCheckoutsAtTheSameTimeBothEarnAndNeverOverspend() throws Exception {
        customerWithPoints();
        BookingLifecycleService m4 = module4();
        int before = balance();
        List<Callable<CheckoutReceipt>> checkouts = new ArrayList<>();
        for (String seat : List.of("1A", "1B", "1C", "1D")) { // same type, so the same price
            String hold = m4.createSeatHold(1, 1, List.of(seat), 60L).holdToken();
            checkouts.add(() -> m4.checkout(hold, "CARD", "VISA-4242", null, Map.of(), 100));
        }
        int expected = before;
        ExecutorService threads = Executors.newFixedThreadPool(4);
        try {
            for (Future<CheckoutReceipt> f : threads.invokeAll(checkouts)) {
                expected += floor(f.get().totalPaid()) - 100;
            }
        } finally {
            threads.shutdownNow();
        }
        assertEquals(expected, balance());
        assertEquals(5, historyRows("EARN"));
    }

    @Test
    void module4KeepsWorkingWhileModule5IsStoppedAndRebindsAfterRestart() throws Exception {
        customerWithPoints();
        BookingLifecycleService m4 = module4();
        int before = balance();

        bundle(MODULE5).stop();
        assertNull(ctx.getServiceReference(AuthLoyaltyService.class));
        assertNull(ctx.getServiceReference(CheckoutRedemptionService.class));
        String hold = m4.createSeatHold(1, 1, List.of("2A"), 120L).holdToken();
        assertCheckoutFails(hold, "VISA-4242", 100, "LOYALTY_SERVICE_UNAVAILABLE");
        CheckoutReceipt missed = m4.checkout(hold, "CARD", "VISA-4242", null, Map.of(), 0);
        assertEquals("CONFIRMED", missed.status());

        for (int i = 0; i < 3; i++) { // repeated restarts must not damage the data file
            bundle(MODULE5).start();
            await(() -> module5() != null);
            assertTrue(module5().hasRole(900_001, "ADMIN"));
            if (i < 2) {
                bundle(MODULE5).stop();
            }
        }
        await(() -> sh("m5:status").contains("BOUND"));
        assertEquals(before, balance());

        // Staff can still award the points of the booking made while Module 5 was away, once
        sh("m5:login " + ADMIN + " " + PASSWORD);
        expect("m5:accrue 1 " + missed.bookingReference(), "[POINTS AWARDED]");
        expect("m5:accrue 1 " + missed.bookingReference(), "POINTS_ALREADY_ACCRUED");
        assertEquals(before + floor(missed.totalPaid()), balance());

        // Module 4 has found the restarted service
        String next = m4.createSeatHold(1, 1, List.of("2B"), 60L).holdToken();
        assertEquals(100, m4.checkout(next, "CARD", "VISA-4242", null, Map.of(), 100).pointsRedeemed());
    }

    @Test
    void module5KeepsWorkingWhileModule4IsStoppedAndRebindsAfterRestart() throws Exception {
        customerWithPoints();
        int before = balance();
        String booking = module4().listBookings().get(0).bookingReference();

        bundle(MODULE4).stop();
        expect("m5:status", "Module 4 bookings=UNAVAILABLE");
        assertEquals(before, balance());
        sh("m5:login " + ADMIN + " " + PASSWORD);
        expect("m5:accrue 1 " + booking, "BOOKING_VERIFICATION_UNAVAILABLE");

        bundle(MODULE4).start();
        await(() -> sh("m5:status").contains("BOUND"));
        String hold = module4().createSeatHold(1, 1, List.of("2A"), 60L).holdToken();
        CheckoutReceipt receipt = module4().checkout(hold, "CARD", "VISA-4242", null, Map.of(), 0);
        assertEquals(before + floor(receipt.totalPaid()), balance());
    }

    // ---------------------------------------------------------------- persistence

    @Test
    void dataSurvivesAFullFelixRestartWithACleanBundleCache() throws Exception {
        customerWithPoints();
        module5().redeemPointsForDiscount(1, 300);
        sh("m5:login " + ADMIN + " " + PASSWORD);
        String membership = sh("m5:membership 1");
        String history = sh("m5:history 1");
        String audit = sh("m5:audit 1");
        int balance = balance();
        assertTrue(membership.contains("tier=GOLD"), membership);

        stopFelix();
        startFelix();

        assertEquals(balance, balance());
        sh("m5:login " + ADMIN + " " + PASSWORD);
        assertEquals(membership, sh("m5:membership 1"));
        assertEquals(history, sh("m5:history 1"));
        String auditAfter = sh("m5:audit 1"); // the logins made by balance() add newer rows above the old ones
        assertTrue(auditAfter.endsWith(audit) && audit.contains("POINTS_REDEEMED"), auditAfter);
        assertEquals("CUSTOMER", module5().authenticateAndIssueToken("aina@it.local", PASSWORD).get("role"));
        assertEquals(2, sh("m5:users").lines().filter(l -> l.startsWith("userId=")).count(), "no second first-administrator");
    }

    @Test
    void secondFelixCannotOpenDataThatIsInUse() throws Exception {
        customerWithPoints();
        int before = balance();
        Framework second = launch(); // same data folder, its own H2 bundle
        try {
            BundleContext other = second.getBundleContext();
            await(() -> other.getServiceReference(BookingLifecycleService.class) != null);
            // Felix may still list the service, but nobody can obtain it, so Module 4 treats Module 5 as missing
            ServiceReference<AuthLoyaltyService> listed = other.getServiceReference(AuthLoyaltyService.class);
            assertTrue(listed == null || other.getService(listed) == null, "Module 5 must not run on locked data");
            BookingLifecycleService m4 = other.getService(other.getServiceReference(BookingLifecycleService.class));
            String hold = m4.createSeatHold(1, 1, List.of("2A"), 120L).holdToken();
            RuntimeException ex = assertThrows(RuntimeException.class,
                    () -> m4.checkout(hold, "CARD", "VISA-4242", null, Map.of(), 100));
            assertTrue(ex.getMessage().contains("LOYALTY_SERVICE_UNAVAILABLE"), ex.getMessage());
        } finally {
            second.stop();
            second.waitForStop(10_000);
        }
        assertEquals(before, balance());
    }

    // ---------------------------------------------------------------- helpers

    /** Registers user 1 and makes one large booking (240 family combos), which earns more than 10,000 points: GOLD. */
    private void customerWithPoints() throws Exception {
        expect("m5:register Aina aina@it.local " + PASSWORD, "userId=1 ");
        String hold = module4().createSeatHold(1, 1, List.of("2F"), 60L).holdToken();
        module4().checkout(hold, "CARD", "VISA-4242", null, Map.of("COMBO_FAMILY", 240), 0);
        assertTrue(balance() > 10_000);
    }

    /**
     * Starts a checkout that redeems 500 points and then waits, because the test holds the lock on the promo code row
     * that Module 4 updates right after redeeming. Returns once Module 5 has taken the points.
     */
    private Future<CheckoutReceipt> checkoutBlockedAfterRedeeming(Connection blocker, String hold) throws Exception {
        int before = balance();
        blocker.setAutoCommit(false);
        try (Statement st = blocker.createStatement()) {
            st.execute("SELECT * FROM promo_codes WHERE code = 'WELCOME10' FOR UPDATE");
        }
        BookingLifecycleService m4 = module4();
        CompletableFuture<CheckoutReceipt> result = CompletableFuture.supplyAsync(
                () -> m4.checkout(hold, "CARD", "VISA-4242", "WELCOME10", Map.of(), 500));
        await(() -> balance() == before - 500);
        assertFalse(result.isDone(), "the checkout must still be running");
        return result;
    }

    private void restartModule5AndWaitUntilSettled() throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        System.setOut(new PrintStream(log, true));
        try {
            bundle(MODULE5).start();
            await(() -> log.toString().contains("Unfinished redemption"));
        } finally {
            System.setOut(original);
        }
        await(() -> module5() != null && sh("m5:status").contains("BOUND"));
    }

    private void assertCheckoutFails(String hold, String card, int points, String message) {
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> module4().checkout(hold, "CARD", card, null, Map.of(), points));
        assertTrue(ex.getMessage().contains(message), ex.getMessage());
    }

    private static int floor(BigDecimal amount) {
        return amount.setScale(0, RoundingMode.FLOOR).intValueExact();
    }

    /** Reads the balance as the customer,. */
    private int balance() {
        sh("m5:login aina@it.local " + PASSWORD);
        return Integer.parseInt(sh("m5:balance").replaceAll("(?s).*balance=(\\d+).*", "$1"));
    }

    private long historyRows(String type) {
        sh("m5:login aina@it.local " + PASSWORD);
        return sh("m5:history").lines().filter(l -> l.contains("| " + type)).count();
    }

    private String expect(String command, String expected) {
        String output = sh(command);
        assertTrue(output.contains(expected), command + " should print '" + expected + "' but printed: " + output);
        return output;
    }

    /** Opens a Gogo session through the CommandProcessor service, the same way the interactive shell does. */
    private void openShell() throws Exception {
        String type = "org.apache.felix.service.command.CommandProcessor";
        await(() -> ctx.getServiceReference(type) != null);
        Object processor = ctx.getService(ctx.getServiceReference(type));
        shellOutput = new ByteArrayOutputStream();
        shell = processor.getClass().getMethod("createSession", InputStream.class, OutputStream.class, OutputStream.class)
                .invoke(processor, new ByteArrayInputStream(new byte[0]), shellOutput, shellOutput);
    }

    private String sh(String command) {
        shellOutput.reset();
        try {
            shell.getClass().getMethod("execute", CharSequence.class).invoke(shell, command);
        } catch (ReflectiveOperationException ex) {
            return "command failed: " + ex.getCause();
        }
        return shellOutput.toString(StandardCharsets.UTF_8);
    }

    private void module4Sql(String sql) throws Exception {
        try (Connection c = module4Database().getConnection(); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private DataSource module4Database() throws Exception {
        Class<?> type = bundle("com.h2database").loadClass("org.h2.jdbcx.JdbcDataSource");
        Object ds = type.getDeclaredConstructor().newInstance();
        type.getMethod("setURL", String.class).invoke(ds, "jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1");
        type.getMethod("setUser", String.class).invoke(ds, "sa");
        type.getMethod("setPassword", String.class).invoke(ds, "");
        return (DataSource) ds;
    }

    private AuthLoyaltyService module5() {
        return service(AuthLoyaltyService.class);
    }

    private BookingLifecycleService module4() {
        return service(BookingLifecycleService.class);
    }

    private <T> T service(Class<T> type) {
        ServiceReference<T> ref = ctx.getServiceReference(type);
        return ref == null ? null : ctx.getService(ref);
    }

    private Bundle bundle(String symbolicName) {
        return Arrays.stream(ctx.getBundles()).filter(b -> symbolicName.equals(b.getSymbolicName())).findFirst().orElseThrow();
    }

    private static Path bundleDir() {
        return Path.of(System.getProperty("felix.bundle.dir", "target/felix-dist/bundle")).toAbsolutePath();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!condition.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "timed out waiting for a service");
            Thread.sleep(50);
        }
    }
}
