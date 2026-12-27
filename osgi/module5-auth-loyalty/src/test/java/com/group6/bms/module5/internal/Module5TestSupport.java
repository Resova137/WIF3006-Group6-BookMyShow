package com.group6.bms.module5.internal;

import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.module5.internal.AccountService.Account;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Starts Module 5 on a fresh H2 database for each test. Only Module 4's booking list is faked. */
abstract class Module5TestSupport {

    static final String PASSWORD = "Passw0rd1";
    static final String ADMIN_EMAIL = "admin@test.local";
    static final String SECRET = "unit-test-signing-key-0123456789abcdef";

    /** A clock the test can move forward. */
    static final class TestClock extends Clock {
        volatile Instant now = Instant.parse("2027-01-10T04:00:00Z");

        @Override public ZoneId getZone() { return ZoneId.of("Asia/Kuala_Lumpur"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    final TestClock clock = new TestClock();
    final List<CheckoutReceipt> bookings = new CopyOnWriteArrayList<>();
    final List<String> holds = new CopyOnWriteArrayList<>();
    /** Lets a test do something while Module 5 waits for Module 4. */
    volatile java.util.function.Consumer<String> onGetSeatHold = hold -> { };
    final String jdbcUrl = "jdbc:h2:mem:m5_" + UUID.randomUUID() + ";LOCK_TIMEOUT=10000";
    final BookingLifecycleService module4 = (BookingLifecycleService) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{BookingLifecycleService.class}, (proxy, method, args) -> {
                if (method.getName().equals("listBookings")) {
                    return List.copyOf(bookings);
                }
                if (method.getName().equals("getSeatHold")) {
                    onGetSeatHold.accept((String) args[0]);
                    if (!holds.contains((String) args[0])) {
                        throw new IllegalArgumentException("HOLD_NOT_FOUND: " + args[0]);
                    }
                    return null; // Module 5 only needs to know that Module 4 answered
                }
                if (method.getName().equals("equals")) {
                    return proxy == args[0];
                }
                throw new UnsupportedOperationException(method.getName());
            });

    Module5Operations ops;
    AuthLoyaltyServiceImpl shared;

    @BeforeEach
    void startModule5() {
        ops = start(settings());
        shared = new AuthLoyaltyServiceImpl();
        shared.setOperations(ops);
    }

    @AfterEach
    void stopModule5() {
        ops.deactivate();
    }

    Module5Settings settings() {
        Module5Settings s = new Module5Settings();
        s.jdbcUrl = jdbcUrl;
        s.jwtSecret = SECRET;
        s.adminEmail = ADMIN_EMAIL;
        s.adminPassword = PASSWORD;
        s.clock = clock;
        return s;
    }

    Module5Operations start(Module5Settings settings) {
        Module5Operations started = new Module5Operations();
        started.bindBookingService(module4);
        started.open(settings);
        return started;
    }

    int newCustomer(String name) {
        return ops.register(name, name + "@test.local", PASSWORD).userId();
    }

    String loginAs(String name) {
        return ops.login(name + "@test.local", PASSWORD).accessToken();
    }

    String adminToken() {
        return loginAs("admin");
    }

    /** Registers a user, lets the administrator give the role, and returns the user's token. */
    String newUserWithRole(String name, Role role) {
        Account a = ops.account(adminToken(), newCustomer(name));
        ops.changeRole(adminToken(), a.userId(), role.name());
        return loginAs(name);
    }

    /** Adds a booking as Module 4 would list it: newest first. */
    String addBooking(int userId, String totalPaid, String status) {
        String reference = "BMS-OSGI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        bookings.add(0, new CheckoutReceipt(reference, "HOLD-1", userId, 1, "Dune: Part Two", List.of("1A"),
                new BigDecimal(totalPaid), "None", BigDecimal.ZERO, false, null, BigDecimal.ZERO,
                new BigDecimal(totalPaid), "CARD", "SIM-1", "sandbox", "qr", status));
        return reference;
    }

    /** Adds a booking whose checkout used points. */
    void addBookingWithPoints(int userId, String holdToken, int points) {
        bookings.add(0, new CheckoutReceipt("BMS-" + holdToken, holdToken, userId, 1, "Dune: Part Two", List.of("1A"),
                BigDecimal.TEN, "None", BigDecimal.ZERO, false, null, BigDecimal.ZERO, points, BigDecimal.ONE,
                BigDecimal.TEN, "CARD", "SIM-1", "sandbox", "qr", "CONFIRMED"));
    }

    /** Books and earns points the way a real checkout does. */
    void earn(int userId, int points) {
        addBooking(userId, points + ".00", "CONFIRMED");
        shared.accrueLoyaltyPoints(userId, new BigDecimal(points + ".00"));
    }

    static void assertRefused(String code, Executable action) {
        assertEquals(code, assertThrows(Module5Exception.class, action).code());
    }

    /** Reads the database directly, without going through Module 5's code. */
    String readDirectly(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** Runs all tasks at the same moment; returns each result, or the exception it threw. */
    static List<Object> runTogether(List<Callable<?>> tasks) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(threads.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (RuntimeException ex) {
                        return ex;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            threads.shutdownNow();
        }
    }

    static long countRefused(List<Object> results, String code) {
        return results.stream().filter(r -> r instanceof Module5Exception ex && ex.code().equals(code)).count();
    }
}
