package com.group6.bms.osgi.runtime;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module4.BookingLifecycleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;
import org.osgi.service.cm.ConfigurationAdmin;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real embedded Apache Felix OSGi R8 container integration tests (run via maven-failsafe-plugin).
 * Verifies:
 * 1. Every single staged OSGi bundle resolves and reaches Bundle.ACTIVE (zero Unresolved requirements)
 * 2. MANIFEST.MF Export-Package / Private-Package encapsulation headers
 * 3. Full M4.1-M4.5 + 2-thread concurrency + negative tests + UAT-03 inside OSGi
 * 4. Runtime bundle hot-unplug (stop) -> graceful CLI degradation -> hot-restart (start)
 * 5. Live ConfigurationAdmin reconfiguration via two-argument getConfiguration(pid, "?") -> @Modified
 */
class FelixContainerIT {

    private Framework framework;
    private BundleContext ctx;
    private Path storageDir;
    private Path bundleDir;

    @BeforeEach
    void startEmbeddedFelix() throws Exception {
        String configuredDir = System.getProperty("felix.bundle.dir", "target/felix-dist/bundle");
        bundleDir = Path.of(configuredDir).toAbsolutePath();
        assertTrue(Files.isDirectory(bundleDir), "Bundle directory must exist: " + bundleDir);

        storageDir = Files.createTempDirectory("felix-it-cache-");

        ServiceLoader<FrameworkFactory> loader = ServiceLoader.load(FrameworkFactory.class);
        FrameworkFactory factory = loader.findFirst()
                .orElseThrow(() -> new IllegalStateException("Apache Felix FrameworkFactory not found on test classpath"));

        Map<String, String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, storageDir.toString());
        config.put(Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);
        // Share API and ConfigAdmin packages across system bundle so IT assertions can invoke typed OSGi services directly
        config.put(Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                "com.group6.bms.api.dto;version=\"1.0.0\"," +
                "com.group6.bms.api.module1;version=\"1.0.0\"," +
                "com.group6.bms.api.module2;version=\"1.0.0\"," +
                "com.group6.bms.api.module3;version=\"1.0.0\"," +
                "com.group6.bms.api.module4;version=\"1.0.0\"," +
                "com.group6.bms.api.module5;version=\"1.0.0\"," +
                "org.osgi.service.cm;version=\"1.6.1\"");
        // Disable interactive Gogo shell prompt inside automated CI tests so stdin does not block
        config.put("gosh.args", "--nointeractive");

        framework = factory.newFramework(config);
        framework.start();
        ctx = framework.getBundleContext();

        List<Path> jars;
        try (var stream = Files.list(bundleDir)) {
            jars = stream.filter(p -> p.toString().endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        assertFalse(jars.isEmpty(), "Expected OSGi bundles in " + bundleDir);

        List<Bundle> installed = new ArrayList<>();
        for (Path jar : jars) {
            installed.add(ctx.installBundle(jar.toUri().toString()));
        }
        for (Bundle b : installed) {
            if (b.getHeaders().get(Constants.FRAGMENT_HOST) == null) {
                b.start();
            }
        }
    }

    @AfterEach
    void stopEmbeddedFelix() throws Exception {
        if (framework != null) {
            framework.stop();
            framework.waitForStop(10_000);
        }
        if (storageDir != null && Files.exists(storageDir)) {
            try (var walk = Files.walk(storageDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    @Test
    void allBundlesAreActiveAndManifestEncapsulationIsStrict() throws Exception {
        // 1. Assert EVERY bundle in Felix reached Bundle.ACTIVE (System Bundle 0 + 12 deployed bundles = 13 total)
        Bundle[] bundles = ctx.getBundles();
        assertEquals(13, bundles.length, "Expected System Bundle 0 + 12 deployed runtime/Group 6 bundles = 13 total");
        for (Bundle b : bundles) {
            assertEquals(Bundle.ACTIVE, b.getState(),
                    "Bundle failed to activate: " + b.getSymbolicName() + " (state=" + b.getState() + ")");
        }

        // 2. Verify MANIFEST.MF strict encapsulation on built bundle JARs
        Path apiJar = findJar("bookmyshow-api");
        try (JarFile jf = new JarFile(apiJar.toFile())) {
            Manifest mf = jf.getManifest();
            String exports = mf.getMainAttributes().getValue("Export-Package");
            assertNotNull(exports, "bookmyshow-api must export shared service contracts");
            assertTrue(exports.contains("com.group6.bms.api.module4"), "Must export Module 4 contract");
            assertTrue(exports.contains("com.group6.bms.api.module1"), "Must export Module 1 slot");
            assertTrue(exports.contains("com.group6.bms.api.module5"), "Must export Module 5 slot");
        }

        Path m4Jar = findJar("module4-booking");
        try (JarFile jf = new JarFile(m4Jar.toFile())) {
            Manifest mf = jf.getManifest();
            String exports = mf.getMainAttributes().getValue("Export-Package");
            String imports = mf.getMainAttributes().getValue("Import-Package");
            String dsComp = mf.getMainAttributes().getValue("Service-Component");
            String provides = mf.getMainAttributes().getValue("Provide-Capability");
            assertTrue(exports == null || exports.isBlank(),
                    "module4-booking MUST NOT export internal packages, found: " + exports);
            assertNotNull(jf.getJarEntry("com/group6/bms/module4/internal/BookingLifecycleServiceImpl.class"),
                    "Internal implementation class must be packaged privately inside module4-booking JAR");
            assertNotNull(dsComp);
            assertTrue(dsComp.contains("BookingLifecycleServiceImpl.xml"), "Must declare DS Service-Component descriptor");
            assertNotNull(provides);
            assertTrue(provides.contains("com.group6.bms.api.module4.BookingLifecycleService"),
                    "Must provide BookingLifecycleService capability");
            assertNotNull(imports);
            assertTrue(imports.contains("org.h2.jdbcx"), "Must import org.h2.jdbcx instead of using DriverManager");
        }

        // 3. Prove real runtime per-bundle classloader isolation: demo-cli CANNOT load module4's private implementation class!
        Bundle demoCliBundle = findBundle("com.group6.bms.osgi.demo-cli");
        assertNotNull(demoCliBundle);
        assertThrows(ClassNotFoundException.class,
                () -> demoCliBundle.loadClass("com.group6.bms.module4.internal.BookingLifecycleServiceImpl"),
                "OSGi classloader isolation must prevent demo-cli from loading module4-booking's private class");
    }

    @Test
    void module4FullLifecycleConcurrencyAndUat03PassInsideOsgi() throws Exception {
        BookingLifecycleService svc = awaitService(BookingLifecycleService.class, 5000);
        assertNotNull(svc, "BookingLifecycleService must be registered in OSGi Service Registry");

        // M4.1 Concurrency test: 2 threads race on seat 1F -> strictly 1 succeeds, 1 throws SEAT_CONFLICT
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);
        List<String> tokens = new CopyOnWriteArrayList<>();

        for (int userId : List.of(1, 2)) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    SeatHoldDto hold = svc.createSeatHold(userId, 1, List.of("1F"), 60L);
                    wins.incrementAndGet();
                    tokens.add(hold.holdToken());
                } catch (IllegalStateException ex) {
                    if (ex.getMessage().contains("SEAT_CONFLICT")) {
                        conflicts.incrementAndGet();
                    }
                } catch (InterruptedException ignored) {}
            });
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(1, wins.get(), "Strictly 1 concurrent hold must succeed");
        assertEquals(1, conflicts.get(), "Strictly 1 concurrent hold must fail with SEAT_CONFLICT");
        tokens.forEach(svc::releaseSeatHold);

        // M4.1 Short TTL expiry check (and verify seat 1E is freed for re-acquisition)
        SeatHoldDto shortHold = svc.createSeatHold(1, 1, List.of("1E"), 1L);
        Thread.sleep(1200);
        assertTrue(svc.expireStaleHolds() >= 1);
        assertEquals("EXPIRED", svc.getSeatHold(shortHold.holdToken()).status());
        SeatHoldDto reacquired = svc.createSeatHold(2, 1, List.of("1E"), 60L);
        assertEquals("ACTIVE", reacquired.status());
        svc.releaseSeatHold(reacquired.holdToken());

        // M4.2 Positive (3 valid codes) & negative (4 rejection rules) promos
        PromoCheckResult welcome = svc.validatePromo("WELCOME10", new BigDecimal("50.00"), false);
        assertTrue(welcome.valid());
        assertEquals(0, new BigDecimal("5.00").compareTo(welcome.discountAmount()));
        assertEquals(0, new BigDecimal("45.00").compareTo(welcome.netPayable()));

        PromoCheckResult combo15Ok = svc.validatePromo("COMBO15", new BigDecimal("33.00"), true);
        assertTrue(combo15Ok.valid());
        assertEquals(0, new BigDecimal("5.00").compareTo(combo15Ok.discountAmount()));
        assertEquals(0, new BigDecimal("28.00").compareTo(combo15Ok.netPayable()));

        PromoCheckResult okPromo = svc.validatePromo("WEEKEND20", new BigDecimal("104.00"), true);
        assertTrue(okPromo.valid());
        assertEquals(0, new BigDecimal("20.80").compareTo(okPromo.discountAmount()));
        assertEquals(0, new BigDecimal("83.20").compareTo(okPromo.netPayable()));

        PromoCheckResult expiredPromo = svc.validatePromo("EXPIRED50", new BigDecimal("50.00"), false);
        assertFalse(expiredPromo.valid());
        assertEquals("PROMO_EXPIRED", expiredPromo.errorCode());

        PromoCheckResult quotaPromo = svc.validatePromo("LIMIT0", new BigDecimal("50.00"), false);
        assertFalse(quotaPromo.valid());
        assertEquals("PROMO_QUOTA_EXHAUSTED", quotaPromo.errorCode());

        PromoCheckResult comboReqPromo = svc.validatePromo("COMBO15", new BigDecimal("50.00"), false);
        assertFalse(comboReqPromo.valid());
        assertEquals("COMBO_REQUIRED", comboReqPromo.errorCode());

        PromoCheckResult minSpendPromo = svc.validatePromo("WEEKEND20", new BigDecimal("18.00"), false);
        assertFalse(minSpendPromo.valid());
        assertEquals("MIN_SPEND_NOT_MET", minSpendPromo.errorCode());

        // M4.5 Concessions catalogue + positive combo checkouts for COMBO_POPCORN and COMBO_COUPLE
        List<ConcessionDto> concessions = svc.listConcessions();
        assertEquals(3, concessions.size(), "Expected 3 seeded F&B combos");
        assertEquals(List.of("COMBO_POPCORN", "COMBO_COUPLE", "COMBO_FAMILY"),
                concessions.stream().map(ConcessionDto::code).toList());

        // Positive checkout with COMBO_POPCORN (RM 15) + COMBO15 (-RM 5) on seat 2A (RM 28) -> RM 38.00
        SeatHoldDto popcornHold = svc.createSeatHold(1, 1, List.of("2A"), 60L);
        CheckoutReceipt popcornReceipt = svc.checkout(popcornHold.holdToken(), "FPX", "FPX-MBB-8899", "COMBO15",
                Map.of("COMBO_POPCORN", 1));
        assertEquals("CONFIRMED", popcornReceipt.status());
        assertTrue(popcornReceipt.foodAttached());
        assertEquals(0, new BigDecimal("15.00").compareTo(popcornReceipt.comboTotal()));
        assertEquals(0, new BigDecimal("38.00").compareTo(popcornReceipt.totalPaid()));
        CancelReceipt popcornCancel = svc.cancelBooking(popcornReceipt.bookingReference(), "M4.5 COMBO_POPCORN cleanup");
        assertEquals(80, popcornCancel.refundPercent());
        assertEquals(0, new BigDecimal("30.40").compareTo(popcornCancel.refundAmount()));

        // Positive checkout with COMBO_COUPLE (RM 28) on seat 2B (RM 28) -> RM 56.00 -> 80% refund RM 44.80
        SeatHoldDto coupleHold = svc.createSeatHold(1, 1, List.of("2B"), 60L);
        CheckoutReceipt coupleReceipt = svc.checkout(coupleHold.holdToken(), "EWALLET", "TNG-9911", null,
                Map.of("COMBO_COUPLE", 1));
        assertEquals("CONFIRMED", coupleReceipt.status());
        assertTrue(coupleReceipt.foodAttached());
        assertEquals(0, new BigDecimal("28.00").compareTo(coupleReceipt.comboTotal()));
        assertEquals(0, new BigDecimal("56.00").compareTo(coupleReceipt.totalPaid()));
        CancelReceipt coupleCancel = svc.cancelBooking(coupleReceipt.bookingReference(), "M4.5 COMBO_COUPLE cleanup");
        assertEquals(80, coupleCancel.refundPercent());
        assertEquals(0, new BigDecimal("44.80").compareTo(coupleCancel.refundAmount()));

        // UAT-03 End-to-End inside OSGi: Hold -> Simulated decline retry (0000 & DECLINE) -> Checkout (CARD + COMBO_FAMILY + WEEKEND20) -> Cancel 80%
        SeatHoldDto uatHold = svc.createSeatHold(1, 1, List.of("2C", "2D"), 120L);
        IllegalStateException declineZeroEx = assertThrows(IllegalStateException.class, () ->
                svc.checkout(uatHold.holdToken(), "CARD", "VISA-0000", "WEEKEND20", Map.of("COMBO_FAMILY", 1)));
        assertTrue(declineZeroEx.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
        assertEquals("ACTIVE", svc.getSeatHold(uatHold.holdToken()).status(), "Hold must stay ACTIVE after 0000 sandbox decline");

        IllegalStateException declineKeywordEx = assertThrows(IllegalStateException.class, () ->
                svc.checkout(uatHold.holdToken(), "CARD", "CARD-DECLINE", "WEEKEND20", Map.of("COMBO_FAMILY", 1)));
        assertTrue(declineKeywordEx.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
        assertEquals("ACTIVE", svc.getSeatHold(uatHold.holdToken()).status(), "Hold must stay ACTIVE after DECLINE keyword sandbox decline");

        CheckoutReceipt receipt = svc.checkout(uatHold.holdToken(), "CARD", "VISA-4242", "WEEKEND20", Map.of("COMBO_FAMILY", 1));
        assertEquals("CONFIRMED", receipt.status());
        assertTrue(receipt.foodAttached());
        assertEquals(0, new BigDecimal("83.20").compareTo(receipt.totalPaid()));
        assertTrue(receipt.qrPayload().contains(receipt.bookingReference()));

        // Confirm ShowSeat.is_food_attached=true in H2 via listShows
        ShowInfo show1 = svc.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
        SeatInfo seat2C = show1.seats().stream().filter(s -> s.seatNo().equals("2C")).findFirst().orElseThrow();
        assertFalse(seat2C.available());
        assertTrue(seat2C.foodAttached());

        // Cancel Show #1 (+48h >= 24h -> 80% of RM83.20 = RM66.56)
        CancelReceipt cancel1 = svc.cancelBooking(receipt.bookingReference(), "UAT-03 OSGi verification");
        assertEquals(80, cancel1.refundPercent());
        assertEquals(0, new BigDecimal("66.56").compareTo(cancel1.refundAmount()));
        assertTrue(cancel1.foodFlagReset());

        // Re-query H2 directly via listShows() to confirm seats 2A, 2B, 2C & 2D are AVAILABLE and foodAttached=false
        ShowInfo show1AfterCancel = svc.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
        for (String releasedSeatNo : List.of("2A", "2B", "2C", "2D")) {
            SeatInfo seatAfter = show1AfterCancel.seats().stream()
                    .filter(s -> s.seatNo().equals(releasedSeatNo)).findFirst().orElseThrow();
            assertTrue(seatAfter.available() && !seatAfter.foodAttached(),
                    "Seat " + releasedSeatNo + " must be available and foodAttached=false in H2 after cancellation");
        }

        // Repeat cancellation must be rejected (matches Spring Boot HTTP 409 / TC-M4-04)
        IllegalStateException repeatEx = assertThrows(IllegalStateException.class,
                () -> svc.cancelBooking(receipt.bookingReference(), "duplicate cancel"));
        assertTrue(repeatEx.getMessage().contains("BOOKING_ALREADY_CANCELLED"));

        // Edge-case guards: invalid TTL override, negative combo quantity, and expired-hold checkout rejected
        assertThrows(IllegalArgumentException.class, () -> svc.createSeatHold(1, 1, List.of("1C"), -5L));
        SeatHoldDto negComboHold = svc.createSeatHold(1, 1, List.of("1C"), 60L);
        assertThrows(IllegalArgumentException.class, () ->
                svc.checkout(negComboHold.holdToken(), "CARD", "VISA-4242", null, Map.of("COMBO_POPCORN", -1)));
        svc.releaseSeatHold(negComboHold.holdToken());

        SeatHoldDto expiringHold = svc.createSeatHold(1, 1, List.of("1D"), 1L);
        Thread.sleep(1150);
        IllegalStateException expiredCheckoutEx = assertThrows(IllegalStateException.class, () ->
                svc.checkout(expiringHold.holdToken(), "CARD", "VISA-4242", null, Map.of()));
        assertTrue(expiredCheckoutEx.getMessage().contains("HOLD_NOT_ACTIVE"));

        // Also verify 50% tier (Show #2 +6h) and 0% tier (Show #3 +1h)
        SeatHoldDto h2 = svc.createSeatHold(1, 2, List.of("1A"), 60L);
        CheckoutReceipt b2 = svc.checkout(h2.holdToken(), "FPX", "FPX-MBB", null, Map.of());
        CancelReceipt c2 = svc.cancelBooking(b2.bookingReference(), "50% tier");
        assertEquals(50, c2.refundPercent());
        assertEquals(0, new BigDecimal("9.00").compareTo(c2.refundAmount()));

        SeatHoldDto h3 = svc.createSeatHold(1, 3, List.of("1A"), 60L);
        CheckoutReceipt b3 = svc.checkout(h3.holdToken(), "EWALLET", "TNG-1234", null, Map.of());
        CancelReceipt c3 = svc.cancelBooking(b3.bookingReference(), "0% tier");
        assertEquals(0, c3.refundPercent());
        assertEquals(0, new BigDecimal("0.00").compareTo(c3.refundAmount()));
    }

    @Test
    void runtimeHotPlugAndLiveConfigAdminReconfigurationWorkWithoutRestart() throws Exception {
        Bundle module4Bundle = findBundle("com.group6.bms.osgi.module4-booking");
        assertNotNull(module4Bundle);

        Object cliService = awaitServiceByFilter("(osgi.command.scope=bms)", 5000);
        assertNotNull(cliService, "Gogo CLI service component must be registered");
        Method statusMethod = cliService.getClass().getMethod("status");

        // 1. Online initially
        String onlineStatus = (String) statusMethod.invoke(cliService);
        assertTrue(onlineStatus.contains("[ONLINE]"), "Expected ONLINE before stop, got: " + onlineStatus);

        // 2. Dynamic hot-unplug: stop module4-booking -> service disappears, CLI degrades gracefully
        module4Bundle.stop();
        assertEquals(Bundle.RESOLVED, module4Bundle.getState());
        assertNull(ctx.getServiceReference(BookingLifecycleService.class),
                "BookingLifecycleService must be unregistered immediately when module4-booking stops");
        String degradedStatus = (String) statusMethod.invoke(cliService);
        assertTrue(degradedStatus.contains("[DEGRADED]"), "Expected graceful [DEGRADED], got: " + degradedStatus);

        // 3. Dynamic hot-recovery: start module4-booking -> service rebinds dynamically!
        module4Bundle.start();
        assertEquals(Bundle.ACTIVE, module4Bundle.getState());
        BookingLifecycleService rebound = awaitService(BookingLifecycleService.class, 5000);
        assertNotNull(rebound, "BookingLifecycleService must rebind on bundle start");
        String recoveredStatus = (String) statusMethod.invoke(cliService);
        assertTrue(recoveredStatus.contains("[ONLINE]"), "Expected [ONLINE] after hot restart, got: " + recoveredStatus);

        // 4. Live ConfigurationAdmin reconfiguration via demo-cli's bms:reconfig (two-arg getConfiguration(pid, "?"))
        Method reconfigMethod = cliService.getClass().getMethod("reconfig", long.class, int.class, int.class);
        reconfigMethod.invoke(cliService, 45L, 90, 60);

        // Poll up to 3 seconds for asynchronous ConfigAdmin -> DS @Modified delivery
        long deadline = System.currentTimeMillis() + 3000;
        PolicySnapshot updated = rebound.getPolicy();
        while (System.currentTimeMillis() < deadline
                && (updated.holdTtlSeconds() != 45L
                || updated.tierHighRefundPercent() != 90
                || updated.tierMidRefundPercent() != 60)) {
            Thread.sleep(50);
            updated = rebound.getPolicy();
        }
        assertEquals(45L, updated.holdTtlSeconds(), "ConfigAdmin @Modified must update holdTtlSeconds live to 45");
        assertEquals(90, updated.tierHighRefundPercent(), "ConfigAdmin @Modified must update tierHighRefundPercent live to 90");
        assertEquals(60, updated.tierMidRefundPercent(), "ConfigAdmin @Modified must update tierMidRefundPercent live to 60");

        // Verify ConfigAdmin service itself is active and live status reflects new values
        assertNotNull(awaitService(ConfigurationAdmin.class, 5000), "ConfigurationAdmin service must be active");
        String reconfigStatus = (String) statusMethod.invoke(cliService);
        assertTrue(reconfigStatus.contains("holdTtlSeconds=45s") && reconfigStatus.contains("90%") && reconfigStatus.contains("60%"),
                "CLI status must reflect live reconfigured policy, got: " + reconfigStatus);
    }

    private Bundle findBundle(String bsn) {
        for (Bundle b : ctx.getBundles()) {
            if (bsn.equals(b.getSymbolicName())) {
                return b;
            }
        }
        return null;
    }

    private Path findJar(String prefix) throws Exception {
        try (var stream = Files.list(bundleDir)) {
            return stream.filter(p -> p.getFileName().toString().startsWith(prefix) && p.toString().endsWith(".jar"))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing JAR starting with " + prefix));
        }
    }

    private <T> T awaitService(Class<T> type, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ServiceReference<T> ref = ctx.getServiceReference(type);
            if (ref != null) {
                T svc = ctx.getService(ref);
                if (svc != null) return svc;
            }
            Thread.sleep(50);
        }
        return null;
    }

    private Object awaitServiceByFilter(String filter, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ServiceReference<?>[] refs = ctx.getAllServiceReferences(null, filter);
            if (refs != null && refs.length > 0) {
                Object svc = ctx.getService(refs[0]);
                if (svc != null) return svc;
            }
            Thread.sleep(50);
        }
        return null;
    }
}
