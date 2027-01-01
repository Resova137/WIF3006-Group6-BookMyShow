package com.group6.bms.osgi.runtime;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.api.module2.HallOperationsService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;
import org.osgi.service.cm.ConfigurationAdmin;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real embedded Apache Felix OSGi R8 container integration tests (run via
 * maven-failsafe-plugin).
 * Verifies:
 * 1. Every single staged OSGi bundle resolves and reaches Bundle.ACTIVE (zero
 * Unresolved requirements)
 * 2. MANIFEST.MF Export-Package / Private-Package encapsulation headers
 * 3. Full M4.1-M4.5 + 2-thread concurrency + negative tests + UAT-03 inside
 * OSGi
 * 4. Runtime bundle hot-unplug (stop) -> graceful CLI degradation ->
 * hot-restart (start)
 * 5. Live ConfigurationAdmin reconfiguration via two-argument
 * getConfiguration(pid, "?") -> @Modified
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
                .orElseThrow(
                        () -> new IllegalStateException("Apache Felix FrameworkFactory not found on test classpath"));

        Map<String, String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, storageDir.toString());
        config.put(Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);
        // Share API and ConfigAdmin packages across system bundle so IT assertions can
        // invoke typed OSGi services directly
        config.put(Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                "com.group6.bms.api.dto;version=\"1.0.0\"," +
                        "com.group6.bms.api.module1;version=\"1.0.0\"," +
                        "com.group6.bms.api.module2;version=\"1.0.0\"," +
                        "com.group6.bms.api.module3;version=\"1.0.0\"," +
                        "com.group6.bms.api.module4;version=\"1.0.0\"," +
                        "com.group6.bms.api.module5;version=\"1.0.0\"," +
                        "org.osgi.service.cm;version=\"1.6.1\"");
        // Disable interactive Gogo shell prompt inside automated CI tests so stdin does
        // not block
        config.put("gosh.args", "--nointeractive");
        // Module 5 keeps its data in files; a new folder per test keeps tests
        // independent
        config.put("bms.module5.data.dir", storageDir.resolve("module5-data").toString());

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
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    @Test
    void allBundlesAreActiveAndManifestEncapsulationIsStrict() throws Exception {
        // System Bundle 0 + 16 deployed bundles = 17 total,
        // including module1-discovery, module2-hall, module3-notifications and module5-auth-loyalty.
        Bundle[] bundles = ctx.getBundles();

        assertEquals(17, bundles.length,
                "Expected System Bundle 0 + 16 deployed runtime/Group 6 bundles = 17 total");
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
            assertTrue(dsComp.contains("BookingLifecycleServiceImpl.xml"),
                    "Must declare DS Service-Component descriptor");
            assertNotNull(provides);
            assertTrue(provides.contains("com.group6.bms.api.module4.BookingLifecycleService"),
                    "Must provide BookingLifecycleService capability");
            assertNotNull(imports);
            assertTrue(imports.contains("org.h2.jdbcx"), "Must import org.h2.jdbcx instead of using DriverManager");
            assertTrue(imports.contains("com.group6.bms.api.module1"),
                    "Must import Module 1 contract for optional binding");
            assertTrue(imports.contains("com.group6.bms.api.module2"),
                    "Must import Module 2 contract for optional binding");
            assertTrue(imports.contains("com.group6.bms.api.module3"),
                    "Must import Module 3 contract for optional binding");
            assertTrue(imports.contains("com.group6.bms.api.module5"),
                    "Must import Module 5 contract for optional binding");

            // Verify EVERY generated DS <reference> element individually declares OPTIONAL
            // (0..1) + DYNAMIC + GREEDY
            JarEntry dsEntry = jf
                    .getJarEntry("OSGI-INF/com.group6.bms.module4.internal.BookingLifecycleServiceImpl.xml");
            assertNotNull(dsEntry, "DS component XML must exist in module4-booking JAR");
            String dsXml = new String(jf.getInputStream(dsEntry).readAllBytes(), StandardCharsets.UTF_8);
            for (String iface : List.of(
                    "com.group6.bms.api.module1.MovieDiscoveryService",
                    "com.group6.bms.api.module2.HallOperationsService",
                    "com.group6.bms.api.module3.NotificationAnalyticsService",
                    "com.group6.bms.api.module5.AuthLoyaltyService")) {
                String refLine = Arrays.stream(dsXml.split("\\R"))
                        .filter(line -> line.contains("<reference") && line.contains("interface=\"" + iface + "\""))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("DS XML missing <reference> element for " + iface));
                assertTrue(refLine.contains("cardinality=\"0..1\""), iface + " must be OPTIONAL (0..1): " + refLine);
                assertTrue(refLine.contains("policy=\"dynamic\""), iface + " must be DYNAMIC: " + refLine);
                assertTrue(refLine.contains("policy-option=\"greedy\""), iface + " must be GREEDY: " + refLine);
            }
        }

        // 3. Prove real runtime per-bundle classloader isolation: demo-cli CANNOT load
        // module4's private implementation class!
        Bundle demoCliBundle = findBundle("com.group6.bms.osgi.demo-cli");
        assertNotNull(demoCliBundle);
        assertThrows(ClassNotFoundException.class,
                () -> demoCliBundle.loadClass("com.group6.bms.module4.internal.BookingLifecycleServiceImpl"),
                "OSGi classloader isolation must prevent demo-cli from loading module4-booking's private class");
    }

    @Test
    void module4FullLifecycleConcurrencyAndUat03PassInsideOsgi() throws Exception {
        withModule2Stopped(() -> {
            BookingLifecycleService svc = awaitService(BookingLifecycleService.class, 5000);
            assertNotNull(svc, "BookingLifecycleService must be registered in OSGi Service Registry");

            // M4.1 Concurrency test: 2 threads race on seat 1F -> strictly 1 succeeds, 1
            // throws SEAT_CONFLICT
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
                    } catch (InterruptedException ignored) {
                    }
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

            // M4.5 Concessions catalogue + positive combo checkouts for COMBO_POPCORN and
            // COMBO_COUPLE
            List<ConcessionDto> concessions = svc.listConcessions();
            assertEquals(3, concessions.size(), "Expected 3 seeded F&B combos");
            assertEquals(List.of("COMBO_POPCORN", "COMBO_COUPLE", "COMBO_FAMILY"),
                    concessions.stream().map(ConcessionDto::code).toList());

            // Positive checkout with COMBO_POPCORN (RM 15) + COMBO15 (-RM 5) on seat 2A (RM
            // 28) -> RM 38.00
            SeatHoldDto popcornHold = svc.createSeatHold(1, 1, List.of("2A"), 60L);
            CheckoutReceipt popcornReceipt = svc.checkout(popcornHold.holdToken(), "FPX", "FPX-MBB-8899", "COMBO15",
                    Map.of("COMBO_POPCORN", 1));
            assertEquals("CONFIRMED", popcornReceipt.status());
            assertTrue(popcornReceipt.foodAttached());
            assertEquals(0, new BigDecimal("15.00").compareTo(popcornReceipt.comboTotal()));
            assertEquals(0, new BigDecimal("38.00").compareTo(popcornReceipt.totalPaid()));
            CancelReceipt popcornCancel = svc.cancelBooking(popcornReceipt.bookingReference(),
                    "M4.5 COMBO_POPCORN cleanup");
            assertEquals(80, popcornCancel.refundPercent());
            assertEquals(0, new BigDecimal("30.40").compareTo(popcornCancel.refundAmount()));

            // Positive checkout with COMBO_COUPLE (RM 28) on seat 2B (RM 28) -> RM 56.00 ->
            // 80% refund RM 44.80
            SeatHoldDto coupleHold = svc.createSeatHold(1, 1, List.of("2B"), 60L);
            CheckoutReceipt coupleReceipt = svc.checkout(coupleHold.holdToken(), "EWALLET", "TNG-9911", null,
                    Map.of("COMBO_COUPLE", 1));
            assertEquals("CONFIRMED", coupleReceipt.status());
            assertTrue(coupleReceipt.foodAttached());
            assertEquals(0, new BigDecimal("28.00").compareTo(coupleReceipt.comboTotal()));
            assertEquals(0, new BigDecimal("56.00").compareTo(coupleReceipt.totalPaid()));
            CancelReceipt coupleCancel = svc.cancelBooking(coupleReceipt.bookingReference(),
                    "M4.5 COMBO_COUPLE cleanup");
            assertEquals(80, coupleCancel.refundPercent());
            assertEquals(0, new BigDecimal("44.80").compareTo(coupleCancel.refundAmount()));

            // UAT-03 End-to-End inside OSGi: Hold -> Simulated decline retry (0000 &
            // DECLINE) -> Checkout (CARD + COMBO_FAMILY + WEEKEND20) -> Cancel 80%
            SeatHoldDto uatHold = svc.createSeatHold(1, 1, List.of("2C", "2D"), 120L);
            IllegalStateException declineZeroEx = assertThrows(IllegalStateException.class, () -> svc
                    .checkout(uatHold.holdToken(), "CARD", "VISA-0000", "WEEKEND20", Map.of("COMBO_FAMILY", 1)));
            assertTrue(declineZeroEx.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
            assertEquals("ACTIVE", svc.getSeatHold(uatHold.holdToken()).status(),
                    "Hold must stay ACTIVE after 0000 sandbox decline");

            IllegalStateException declineKeywordEx = assertThrows(IllegalStateException.class, () -> svc
                    .checkout(uatHold.holdToken(), "CARD", "CARD-DECLINE", "WEEKEND20", Map.of("COMBO_FAMILY", 1)));
            assertTrue(declineKeywordEx.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
            assertEquals("ACTIVE", svc.getSeatHold(uatHold.holdToken()).status(),
                    "Hold must stay ACTIVE after DECLINE keyword sandbox decline");

            CheckoutReceipt receipt = svc.checkout(uatHold.holdToken(), "CARD", "VISA-4242", "WEEKEND20",
                    Map.of("COMBO_FAMILY", 1));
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

            // Re-query H2 directly via listShows() to confirm seats 2A, 2B, 2C & 2D are
            // AVAILABLE and foodAttached=false
            ShowInfo show1AfterCancel = svc.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
            for (String releasedSeatNo : List.of("2A", "2B", "2C", "2D")) {
                SeatInfo seatAfter = show1AfterCancel.seats().stream()
                        .filter(s -> s.seatNo().equals(releasedSeatNo)).findFirst().orElseThrow();
                assertTrue(seatAfter.available() && !seatAfter.foodAttached(),
                        "Seat " + releasedSeatNo
                                + " must be available and foodAttached=false in H2 after cancellation");
            }

            // Repeat cancellation must be rejected (matches Spring Boot HTTP 409 /
            // TC-M4-04)
            IllegalStateException repeatEx = assertThrows(IllegalStateException.class,
                    () -> svc.cancelBooking(receipt.bookingReference(), "duplicate cancel"));
            assertTrue(repeatEx.getMessage().contains("BOOKING_ALREADY_CANCELLED"));

            // Edge-case guards: invalid TTL override, negative combo quantity, and
            // expired-hold checkout rejected
            assertThrows(IllegalArgumentException.class, () -> svc.createSeatHold(1, 1, List.of("1C"), -5L));
            SeatHoldDto negComboHold = svc.createSeatHold(1, 1, List.of("1C"), 60L);
            assertThrows(IllegalArgumentException.class, () -> svc.checkout(negComboHold.holdToken(), "CARD",
                    "VISA-4242", null, Map.of("COMBO_POPCORN", -1)));
            svc.releaseSeatHold(negComboHold.holdToken());

            SeatHoldDto expiringHold = svc.createSeatHold(1, 1, List.of("1D"), 1L);
            Thread.sleep(1150);
            IllegalStateException expiredCheckoutEx = assertThrows(IllegalStateException.class,
                    () -> svc.checkout(expiringHold.holdToken(), "CARD", "VISA-4242", null, Map.of()));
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
        });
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

        // 2. Dynamic hot-unplug: stop module4-booking -> service disappears, CLI
        // degrades gracefully
        module4Bundle.stop();
        assertEquals(Bundle.RESOLVED, module4Bundle.getState());
        assertNull(ctx.getServiceReference(BookingLifecycleService.class),
                "BookingLifecycleService must be unregistered immediately when module4-booking stops");
        String degradedStatus = (String) statusMethod.invoke(cliService);
        assertTrue(degradedStatus.contains("[DEGRADED]"), "Expected graceful [DEGRADED], got: " + degradedStatus);

        // 3. Dynamic hot-recovery: start module4-booking -> service rebinds
        // dynamically!
        module4Bundle.start();
        assertEquals(Bundle.ACTIVE, module4Bundle.getState());
        BookingLifecycleService rebound = awaitService(BookingLifecycleService.class, 5000);
        assertNotNull(rebound, "BookingLifecycleService must rebind on bundle start");
        String recoveredStatus = (String) statusMethod.invoke(cliService);
        assertTrue(recoveredStatus.contains("[ONLINE]"),
                "Expected [ONLINE] after hot restart, got: " + recoveredStatus);

        // 4. Live ConfigurationAdmin reconfiguration via demo-cli's bms:reconfig
        // (two-arg getConfiguration(pid, "?"))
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
        assertEquals(90, updated.tierHighRefundPercent(),
                "ConfigAdmin @Modified must update tierHighRefundPercent live to 90");
        assertEquals(60, updated.tierMidRefundPercent(),
                "ConfigAdmin @Modified must update tierMidRefundPercent live to 60");

        // Verify ConfigAdmin service itself is active and live status reflects new
        // values
        assertNotNull(awaitService(ConfigurationAdmin.class, 5000), "ConfigurationAdmin service must be active");
        String reconfigStatus = (String) statusMethod.invoke(cliService);
        assertTrue(
                reconfigStatus.contains("holdTtlSeconds=45s") && reconfigStatus.contains("90%")
                        && reconfigStatus.contains("60%"),
                "CLI status must reflect live reconfigured policy, got: " + reconfigStatus);
    }

    @Test
    void standaloneFallbackAndCinemaInitiatedFullRefundWorkWithoutPeerBundles() throws Exception {
        stopRealModule1();
        stopModule5Bundle();
        withModule3Stopped(() -> {
            withModule2Stopped(() -> {
                BookingLifecycleService svc = awaitService(BookingLifecycleService.class, 5000);
                assertNotNull(svc, "BookingLifecycleService must be active even when M1/M2/M3/M5 are absent");

                // Without M1/M2: hold degrades safely to base price (RM 18.00)
                SeatHoldDto hold = svc.createSeatHold(1, 3, List.of("1B"), 60L);
                assertEquals(0, new BigDecimal("18.00").compareTo(hold.seatSubtotal()));

                // Negative points rejected cleanly
                assertThrows(IllegalArgumentException.class,
                        () -> svc.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of(), -10));

                // Requesting pointsToRedeem > 0 without M5 throws LOYALTY_SERVICE_UNAVAILABLE
                // and preserves ACTIVE hold
                IllegalStateException noM5 = assertThrows(IllegalStateException.class,
                        () -> svc.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 200));
                assertTrue(noM5.getMessage().contains("LOYALTY_SERVICE_UNAVAILABLE"));
                assertEquals("ACTIVE", svc.getSeatHold(hold.holdToken()).status());

                // Retrying with pointsToRedeem = 0 succeeds cleanly without M5
                CheckoutReceipt receipt = svc.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 0);
                assertEquals("CONFIRMED", receipt.status());
                assertEquals(0, receipt.pointsRedeemed());
                assertEquals(0, BigDecimal.ZERO.compareTo(receipt.loyaltyDiscountAmount()));
                assertEquals(0, new BigDecimal("18.00").compareTo(receipt.totalPaid()));

                // Gap 4: Show #3 (+1h, normally 0% customer refund) grants 100% full refund
                // when cinemaInitiated=true
                CancelReceipt cancel = svc.cancelBooking(receipt.bookingReference(), "Cinema cancelled screening",
                        true);
                assertEquals("CANCELLED", cancel.status());
                assertTrue(cancel.cinemaInitiated(),
                        "CancelReceipt.cinemaInitiated must be true for cinema-initiated cancellations");
                assertEquals(100, cancel.refundPercent());
                assertEquals(0, new BigDecimal("18.00").compareTo(cancel.refundAmount()));
                assertTrue(cancel.refundTierLabel().contains("100%"));
                assertTrue(cancel.foodFlagReset());

                // Verify backwards-compatible 10-arg CancelReceipt constructor defaults
                // cinemaInitiated=false
                CancelReceipt legacyReceipt = new CancelReceipt(
                        "BMS-LEGACY", "CANCELLED", 48L, ">=24h", 80,
                        new BigDecimal("18.00"), new BigDecimal("14.40"), "REFUND-1", List.of("1B"), true);
                assertFalse(legacyReceipt.cinemaInitiated());

                // Verify demo-cli exposes both legacy (5-arg/1-arg) and extended (6-arg/2-arg)
                // Gogo commands
                Object cliService = awaitServiceByFilter("(osgi.command.scope=bms)", 5000);
                assertNotNull(cliService);
                assertNotNull(cliService.getClass().getMethod("checkout", String.class, String.class, String.class,
                        String.class, String.class));
                assertNotNull(cliService.getClass().getMethod("checkout", String.class, String.class, String.class,
                        String.class, String.class, int.class));
                assertNotNull(cliService.getClass().getMethod("cancel", String.class));
                assertNotNull(cliService.getClass().getMethod("cancel", String.class, boolean.class));

                ShowInfo show3 = svc.listShows().stream().filter(s -> s.showId() == 3).findFirst().orElseThrow();
                SeatInfo seat1B = show3.seats().stream().filter(s -> s.seatNo().equals("1B")).findFirst().orElseThrow();
                assertTrue(seat1B.available() && !seat1B.foodAttached());
            });
        });
    }

    @Test
    void dynamicCrossModuleServiceBindingHandlesAgeBlockedSeatsPricingLoyaltyAndPostCommitFailures() throws Exception {
        stopRealModule1();
        stopModule5Bundle();
        withModule3Stopped(() -> {
            withModule2Stopped(() -> {
                BookingLifecycleService svc = awaitService(BookingLifecycleService.class, 5000);
                assertNotNull(svc);

                AtomicReference<Map<String, Object>> m1Eligibility = new AtomicReference<>(
                        Map.of("eligible", true, "reason", "Eligible"));
                AtomicInteger m1LastMovieId = new AtomicInteger(-1);
                Set<String> m2BlockedSeats = ConcurrentHashMap.newKeySet();
                Map<String, BigDecimal> m2DynamicPrices = new ConcurrentHashMap<>();
                AtomicBoolean m2ReadShowsOnDynamicPrice = new AtomicBoolean(false);
                AtomicInteger m3NotifyCalls = new AtomicInteger(0);
                AtomicBoolean m3SawCancelledInDb = new AtomicBoolean(false);
                AtomicBoolean m3ThrowOnNotify = new AtomicBoolean(false);
                AtomicInteger m5RedeemCalls = new AtomicInteger(0);
                AtomicInteger m5AccrueCalls = new AtomicInteger(0);
                AtomicBoolean m5SawBookingInDb = new AtomicBoolean(false);
                AtomicBoolean m5ThrowOnAccrue = new AtomicBoolean(false);
                AtomicBoolean m5ThrowOnRedeem = new AtomicBoolean(false);
                AtomicReference<BigDecimal> m5RedeemDiscount = new AtomicReference<>(new BigDecimal("5.00"));

                MovieDiscoveryService m1Stub = new MovieDiscoveryService() {
                    @Override
                    public List<Map<String, Object>> searchMovies(String g, String l, Double r, String s) {
                        return List.of();
                    }

                    @Override
                    public Map<String, Object> submitVerifiedReview(int u, int m, int r, String c) {
                        return Map.of();
                    }

                    @Override
                    public List<Map<String, Object>> recommendMovies(int u, int limit) {
                        return List.of();
                    }

                    @Override
                    public Map<String, Object> manageWatchlist(int u, int m, boolean add) {
                        return Map.of();
                    }

                    @Override
                    public Map<String, Object> checkAgeEligibility(int userId, int movieId) {
                        m1LastMovieId.set(movieId);
                        return m1Eligibility.get();
                    }
                };

                HallOperationsService m2Stub = new HallOperationsService() {
                    @Override
                    public boolean hasSchedulingConflict(int t, LocalDateTime s, int d, int b) {
                        return false;
                    }

                    @Override
                    public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seats, String reason,
                            boolean blocked) {
                        return Map.of("showId", showId, "blocked", blocked);
                    }

                    @Override
                    public boolean isSeatBlocked(int showId, String seatNo) {
                        return m2BlockedSeats.contains(showId + ":" + seatNo);
                    }

                    @Override
                    public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
                        if (m2ReadShowsOnDynamicPrice.get()) {
                            // Simulates M2 occupancy-driven dynamic pricing reading M4's shows!
                            svc.listShows();
                        }
                        return m2DynamicPrices.get(showId + ":" + seatNo);
                    }

                    @Override
                    public List<String> detectAffectedBookings(int showId) {
                        return svc.listBookings().stream()
                                .filter(b -> b.showId() == showId && "CONFIRMED".equals(b.status()))
                                .map(CheckoutReceipt::bookingReference)
                                .toList();
                    }

                    @Override
                    public double calculateHallOccupancyRate(int showId) {
                        return 0.0;
                    }
                };

                NotificationAnalyticsService m3Stub = new NotificationAnalyticsService() {
                    @Override
                    public Map<String, Object> dispatchSimulatedNotification(int u, String c, String e, String m) {
                        return Map.of();
                    }

                    @Override
                    public Map<String, Object> joinWaitlist(int userId, int showId) {
                        return Map.of("userId", userId, "showId", showId, "status", "WAITLISTED");
                    }

                    @Override
                    public List<Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount) {
                        m3NotifyCalls.incrementAndGet();
                        // Proves post-commit AND lock-free re-entry (listBookings does not deadlock)
                        boolean sawCancelled = svc.listBookings().stream()
                                .anyMatch(b -> b.showId() == showId && "CANCELLED".equals(b.status()));
                        m3SawCancelledInDb.set(sawCancelled);
                        if (m3ThrowOnNotify.get()) {
                            throw new RuntimeException("Simulated OSGi M3 waitlist dispatch failure");
                        }
                        return List.of(Map.of("showId", showId, "releasedSeatCount", releasedSeatCount));
                    }

                    @Override
                    public Map<String, Object> getBoxOfficeAnalytics(LocalDate f, LocalDate t, Integer m, Integer th) {
                        return Map.of();
                    }

                    @Override
                    public Map<String, Object> getDemandAndCancellationTrends(LocalDate f, LocalDate t) {
                        return Map.of();
                    }

                    @Override
                    public byte[] exportBoxOfficeReport(String fmt, LocalDate f, LocalDate t) {
                        return new byte[0];
                    }
                };

                AuthLoyaltyService m5Stub = new AuthLoyaltyService() {
                    @Override
                    public Map<String, Object> authenticateAndIssueToken(String e, String p) {
                        return Map.of();
                    }

                    @Override
                    public boolean hasRole(int u, String r) {
                        return true;
                    }

                    @Override
                    public Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid) {
                        m5AccrueCalls.incrementAndGet();
                        // Proves post-commit persistence in H2
                        boolean sawConfirmed = svc.listBookings().stream()
                                .anyMatch(b -> b.userId() == userId && "CONFIRMED".equals(b.status())
                                        && b.totalPaid().compareTo(amountPaid) == 0);
                        m5SawBookingInDb.set(sawConfirmed);
                        if (m5ThrowOnAccrue.get()) {
                            throw new RuntimeException("Simulated OSGi M5 loyalty accrual failure");
                        }
                        return Map.of("pointsEarned", amountPaid.intValue());
                    }

                    @Override
                    public BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem) {
                        m5RedeemCalls.incrementAndGet();
                        if (m5ThrowOnRedeem.get()) {
                            throw new IllegalArgumentException("Insufficient loyalty points balance");
                        }
                        return m5RedeemDiscount.get();
                    }

                    @Override
                    public List<Map<String, Object>> setAccountActiveAndGetAudit(int u, boolean a, String r) {
                        return List.of();
                    }
                };

                ServiceRegistration<MovieDiscoveryService> r1 = ctx.registerService(MovieDiscoveryService.class, m1Stub,
                        null);
                ServiceRegistration<HallOperationsService> r2 = ctx.registerService(HallOperationsService.class, m2Stub,
                        null);
                ServiceRegistration<NotificationAnalyticsService> r3 = ctx
                        .registerService(NotificationAnalyticsService.class, m3Stub, null);
                ServiceRegistration<AuthLoyaltyService> r5 = ctx.registerService(AuthLoyaltyService.class, m5Stub,
                        null);

                try {
                    // Verify shared contract updates (M1 default legacy bridge, M2 List<String>, M3
                    // joinWaitlist)
                    assertTrue(m1Stub.isAgeEligible(1, 1));
                    assertEquals("WAITLISTED", m3Stub.joinWaitlist(1, 1).get("status"));

                    // 1. Link 1: M1 denies underage hold with reason (also verify Show #3 maps to
                    // movieId=2)
                    m1Eligibility.set(Map.of("eligible", false, "reason", "Rated 18: customer underage"));
                    IllegalArgumentException ageEx = assertThrows(IllegalArgumentException.class,
                            () -> svc.createSeatHold(1, 3, List.of("1C"), 60L));
                    assertTrue(ageEx.getMessage().contains("AGE_NOT_ELIGIBLE"));
                    assertTrue(ageEx.getMessage().contains("Rated 18: customer underage"));
                    assertEquals(2, m1LastMovieId.get(), "Show #3 (Interstellar IMAX) must pass movieId=2 to M1");

                    // 2. Gap 7: M2 blocks maintenance seat 1A on Show #1 -> atomic rejection with
                    // SEAT_BLOCKED (1B NOT held!)
                    m1Eligibility.set(Map.of("eligible", true, "reason", "Eligible"));
                    m2BlockedSeats.add("1:1A");
                    IllegalStateException blockedEx = assertThrows(IllegalStateException.class,
                            () -> svc.createSeatHold(1, 1, List.of("1A", "1B"), 60L));
                    assertTrue(blockedEx.getMessage().contains("SEAT_BLOCKED"));
                    assertTrue(blockedEx.getMessage().contains("1A"));

                    // 3. Link 2: Dynamic pricing overrides Classic seat 1B from RM 18 -> RM 32.50,
                    // EVEN when an expired hold
                    // exists and M2 reads svc.listShows() inside calculateDynamicPrice (must NOT
                    // deadlock/timeout on H2!).
                    SeatHoldDto staleHold = svc.createSeatHold(2, 1, List.of("1E"), 1L);
                    Thread.sleep(1150);
                    m2ReadShowsOnDynamicPrice.set(true);
                    m2DynamicPrices.put("1:1B", new BigDecimal("32.50"));
                    SeatHoldDto dynHold = svc.createSeatHold(1, 1, List.of("1B"), 120L);
                    assertEquals(0, new BigDecimal("32.50").compareTo(dynHold.seatSubtotal()),
                            "M2 dynamic price must succeed even when M2 calls svc.listShows() after a stale hold expires");
                    assertEquals("EXPIRED", svc.getSeatHold(staleHold.holdToken()).status());
                    m2ReadShowsOnDynamicPrice.set(false);

                    // 4. Rule 3: Declined payment (0000 and DECLINE) with pointsToRedeem=200 must
                    // NEVER deduct points
                    IllegalStateException decline0 = assertThrows(IllegalStateException.class,
                            () -> svc.checkout(dynHold.holdToken(), "CARD", "VISA-0000", null, Map.of(), 200));
                    assertTrue(decline0.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
                    assertEquals(0, m5RedeemCalls.get(), "Declined payment (0000) must not redeem points");
                    assertEquals(0, m5AccrueCalls.get(), "Declined payment (0000) must not accrue points");

                    IllegalStateException declineKw = assertThrows(IllegalStateException.class,
                            () -> svc.checkout(dynHold.holdToken(), "CARD", "CARD-DECLINE", null, Map.of(), 200));
                    assertTrue(declineKw.getMessage().contains("SIMULATED_PAYMENT_DECLINED"));
                    assertEquals(0, m5RedeemCalls.get(), "Declined payment (DECLINE) must not redeem points");

                    // 4b. M5 insufficient points throws -> checkout rolls back and hold stays
                    // ACTIVE, zero accrual
                    m5ThrowOnRedeem.set(true);
                    assertThrows(IllegalArgumentException.class,
                            () -> svc.checkout(dynHold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 9999));
                    assertEquals(1, m5RedeemCalls.get());
                    assertEquals(0, m5AccrueCalls.get());
                    assertEquals("ACTIVE", svc.getSeatHold(dynHold.holdToken()).status());
                    m5ThrowOnRedeem.set(false);
                    m5RedeemCalls.set(0);

                    // 5. Rule 3 + Link 3a + Rule 2 + Link 3b: Approved payment redeems 200 pts (-RM
                    // 5.00 -> RM 27.50),
                    // and post-commit M5 accrual failure NEVER rolls back the confirmed booking!
                    m5ThrowOnAccrue.set(true);
                    CheckoutReceipt receipt = svc.checkout(dynHold.holdToken(), "CARD", "VISA-4242", null, Map.of(),
                            200);
                    assertEquals("CONFIRMED", receipt.status());
                    assertEquals(200, receipt.pointsRedeemed());
                    assertEquals(0, new BigDecimal("5.00").compareTo(receipt.loyaltyDiscountAmount()));
                    assertEquals(0, new BigDecimal("27.50").compareTo(receipt.totalPaid()));
                    assertEquals(1, m5RedeemCalls.get());
                    assertEquals(1, m5AccrueCalls.get());
                    assertTrue(m5SawBookingInDb.get(), "M5 accrueLoyaltyPoints must run strictly AFTER DB commit");
                    assertTrue(m2Stub.detectAffectedBookings(1).contains(receipt.bookingReference()),
                            "M2.detectAffectedBookings must return List<String> containing the booking reference");

                    // 6. Rule 2 + Link 4: Post-commit M3 waitlist failure NEVER rolls back
                    // cancellation or seat release!
                    m3ThrowOnNotify.set(true);
                    CancelReceipt cancel = svc.cancelBooking(receipt.bookingReference(), "Customer cancel", false);
                    assertEquals("CANCELLED", cancel.status());
                    assertFalse(cancel.cinemaInitiated(), "Customer cancellation must set cinemaInitiated=false");
                    assertEquals(1, m3NotifyCalls.get());
                    assertTrue(m3SawCancelledInDb.get(),
                            "M3 notifyWaitlistOnSeatRelease must run strictly AFTER DB commit");
                    ShowInfo show1After = svc.listShows().stream().filter(s -> s.showId() == 1).findFirst()
                            .orElseThrow();
                    SeatInfo seat1BAfter = show1After.seats().stream().filter(s -> s.seatNo().equals("1B")).findFirst()
                            .orElseThrow();
                    assertTrue(seat1BAfter.available(), "Seat 1B must remain released in H2 despite M3 exception");

                    // 6b. Gap 4 with M3 bound: cinema-initiated cancellation grants 100% refund and
                    // skips M3 waitlist alert
                    m3ThrowOnNotify.set(false);
                    m3NotifyCalls.set(0);
                    SeatHoldDto show3Hold = svc.createSeatHold(1, 3, List.of("1C"), 60L);
                    CheckoutReceipt show3Receipt = svc.checkout(show3Hold.holdToken(), "CARD", "VISA-4242", null,
                            Map.of(),
                            0);
                    CancelReceipt show3CinemaCancel = svc.cancelBooking(show3Receipt.bookingReference(),
                            "Hall power outage", true);
                    assertTrue(show3CinemaCancel.cinemaInitiated());
                    assertEquals(100, show3CinemaCancel.refundPercent());
                    assertEquals(0, m3NotifyCalls.get(),
                            "Cinema-initiated show cancellation must skip M3 waitlist alerts");

                    // 6c. Link 1 edge cases in OSGi: empty map {} denies with default reason; null
                    // map degrades open
                    m1Eligibility.set(Map.of());
                    IllegalArgumentException emptyAgeEx = assertThrows(IllegalArgumentException.class,
                            () -> svc.createSeatHold(1, 1, List.of("1C"), 60L));
                    assertTrue(emptyAgeEx.getMessage().contains("AGE_NOT_ELIGIBLE"));
                    m1Eligibility.set(null);
                    SeatHoldDto nullAgeHold = svc.createSeatHold(1, 1, List.of("1C"), 60L);
                    assertEquals("ACTIVE", nullAgeHold.status());
                    svc.releaseSeatHold(nullAgeHold.holdToken());
                    m1Eligibility.set(Map.of("eligible", true, "reason", "Eligible"));

                    // 6d. B1 parity in OSGi: active hold on a seat blocked / show cancelled
                    // mid-hold is rejected at checkout without deducting points
                    SeatHoldDto midBlockHold = svc.createSeatHold(1, 1, List.of("1D"), 60L);
                    m2BlockedSeats.add("1:1D");
                    int redeemBefore = m5RedeemCalls.get();
                    int accrueBefore = m5AccrueCalls.get();
                    int bookingsBefore = svc.listBookings().size();
                    IllegalStateException midBlockEx = assertThrows(IllegalStateException.class,
                            () -> svc.checkout(midBlockHold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 100));
                    assertTrue(midBlockEx.getMessage().contains("SEAT_BLOCKED"));
                    assertTrue(midBlockEx.getMessage().contains("1D"));
                    assertEquals(redeemBefore, m5RedeemCalls.get(),
                            "Blocked mid-hold checkout must not redeem loyalty points");
                    assertEquals(accrueBefore, m5AccrueCalls.get(),
                            "Blocked mid-hold checkout must not accrue loyalty points");
                    assertEquals(bookingsBefore, svc.listBookings().size(),
                            "Blocked mid-hold checkout must not persist a booking");
                    m2BlockedSeats.remove("1:1D");
                    svc.releaseSeatHold(midBlockHold.holdToken());

                    // 6e. Over-redemption parity in OSGi: discount exceeding payable is rejected
                    // (hold stays ACTIVE, zero booking/accrual),
                    // sub-cent over-redemption reports exact discount without contradicting
                    // payable,
                    // and exact-match discount (RM 18.00 on RM 18.00) succeeds with totalPaid = RM
                    // 0.00.
                    SeatHoldDto overRedeemHold = svc.createSeatHold(1, 3, List.of("1D"), 60L);
                    m5RedeemDiscount.set(new BigDecimal("20.00"));
                    int bookingsBeforeOver = svc.listBookings().size();
                    int accrueBeforeOver = m5AccrueCalls.get();
                    IllegalArgumentException overRedeemEx = assertThrows(IllegalArgumentException.class,
                            () -> svc.checkout(overRedeemHold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 2000));
                    assertTrue(overRedeemEx.getMessage().contains("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));
                    assertEquals("ACTIVE", svc.getSeatHold(overRedeemHold.holdToken()).status());
                    assertEquals(bookingsBeforeOver, svc.listBookings().size());
                    assertEquals(accrueBeforeOver, m5AccrueCalls.get());

                    m5RedeemDiscount.set(new BigDecimal("18.004"));
                    IllegalArgumentException subCentEx = assertThrows(IllegalArgumentException.class,
                            () -> svc.checkout(overRedeemHold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 1801));
                    assertTrue(subCentEx.getMessage().contains("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));
                    assertTrue(subCentEx.getMessage().contains("RM 18.004"),
                            "Sub-cent over-redemption message must preserve exact RM 18.004: "
                                    + subCentEx.getMessage());
                    assertTrue(subCentEx.getMessage().contains("RM 18.00"));
                    assertEquals("ACTIVE", svc.getSeatHold(overRedeemHold.holdToken()).status());

                    m5ThrowOnAccrue.set(false);
                    m5RedeemDiscount.set(new BigDecimal("18.00"));
                    CheckoutReceipt exactMatchReceipt = svc.checkout(overRedeemHold.holdToken(), "CARD", "VISA-4242",
                            null,
                            Map.of(), 1800);
                    assertEquals("CONFIRMED", exactMatchReceipt.status());
                    assertEquals(1800, exactMatchReceipt.pointsRedeemed());
                    assertEquals(0, new BigDecimal("18.00").compareTo(exactMatchReceipt.loyaltyDiscountAmount()));
                    assertEquals(0, new BigDecimal("0.00").compareTo(exactMatchReceipt.totalPaid()));
                    svc.cancelBooking(exactMatchReceipt.bookingReference(), "cleanup exact-match test", true);

                    // 6f. 100%-discount promo (afterPromo == RM 0.00) with pointsToRedeem > 0
                    // rejects BEFORE invoking OSGi M5,
                    // and retrying with pointsToRedeem = 0 succeeds cleanly with totalPaid = RM
                    // 0.00.
                    DataSource osgiH2 = openOsgiH2DataSource();
                    try (Connection conn = osgiH2.getConnection();
                            PreparedStatement ins = conn.prepareStatement(
                                    "INSERT INTO promo_codes (code, description, discount_type, discount_value, min_spend, "
                                            +
                                            "requires_combo, valid_from, valid_until, max_uses, used_count, active) " +
                                            "VALUES ('FREE100_OSGI', '100% OSGi test promo', 'PERCENTAGE', 100.00, 0.00, FALSE, ?, ?, 10, 0, TRUE)")) {
                        LocalDateTime now = LocalDateTime.now();
                        ins.setTimestamp(1, Timestamp.valueOf(now.minusDays(1)));
                        ins.setTimestamp(2, Timestamp.valueOf(now.plusDays(7)));
                        ins.executeUpdate();
                    }
                    try {
                        SeatHoldDto freeHold = svc.createSeatHold(1, 3, List.of("1E"), 60L);
                        m5RedeemDiscount.set(new BigDecimal("1.00"));
                        int redeemBeforeFree = m5RedeemCalls.get();
                        int accrueBeforeFree = m5AccrueCalls.get();
                        IllegalArgumentException freeWithPtsEx = assertThrows(IllegalArgumentException.class,
                                () -> svc.checkout(freeHold.holdToken(), "CARD", "VISA-4242", "FREE100_OSGI", Map.of(),
                                        100));
                        assertTrue(freeWithPtsEx.getMessage().contains("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));
                        assertEquals(redeemBeforeFree, m5RedeemCalls.get(),
                                "100% promo (afterPromo == 0) must reject BEFORE invoking M5.redeemPointsForDiscount");
                        assertEquals(accrueBeforeFree, m5AccrueCalls.get());
                        assertEquals("ACTIVE", svc.getSeatHold(freeHold.holdToken()).status());

                        CheckoutReceipt freeReceipt = svc.checkout(freeHold.holdToken(), "CARD", "VISA-4242",
                                "FREE100_OSGI", Map.of(), 0);
                        assertEquals("CONFIRMED", freeReceipt.status());
                        assertEquals(0, freeReceipt.pointsRedeemed());
                        assertEquals(0, new BigDecimal("0.00").compareTo(freeReceipt.loyaltyDiscountAmount()));
                        assertEquals(0, new BigDecimal("0.00").compareTo(freeReceipt.totalPaid()));
                        assertEquals(redeemBeforeFree, m5RedeemCalls.get());
                        assertEquals(accrueBeforeFree + 1, m5AccrueCalls.get());
                        svc.cancelBooking(freeReceipt.bookingReference(), "cleanup 100% promo test", true);
                    } finally {
                        try (Connection conn = osgiH2.getConnection();
                                PreparedStatement del = conn
                                        .prepareStatement("DELETE FROM promo_codes WHERE code = 'FREE100_OSGI'")) {
                            del.executeUpdate();
                        }
                    }
                } finally {
                    r1.unregister();
                    r2.unregister();
                    r3.unregister();
                    r5.unregister();
                }

                // 7. Dynamic Unbind Verification: After unregistering M1/M2/M3/M5, seat 1A
                // (previously blocked by M2!)
                // is immediately holdable at base price RM 18.00 and pointsToRedeem > 0 reports
                // LOYALTY_SERVICE_UNAVAILABLE
                SeatHoldDto fallbackHold = svc.createSeatHold(1, 1, List.of("1A"), 60L);
                assertEquals(0, new BigDecimal("18.00").compareTo(fallbackHold.seatSubtotal()));
                IllegalStateException afterUnbind = assertThrows(IllegalStateException.class,
                        () -> svc.checkout(fallbackHold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 100));
                assertTrue(afterUnbind.getMessage().contains("LOYALTY_SERVICE_UNAVAILABLE"));
                svc.releaseSeatHold(fallbackHold.holdToken());
            });
        });
    }

    @Test
    void showMetadataBookingTimestampsAndShowRescheduleSyncWorkInsideOsgi() throws Exception {
        stopModule5Bundle();
        withModule2Stopped(() -> {
            BookingLifecycleService svc = awaitService(BookingLifecycleService.class, 5000);
            assertNotNull(svc, "BookingLifecycleService must be registered in OSGi Service Registry");

            // 1. Verify ShowInfo exposes movieId & theaterId on all seeded shows
            List<ShowInfo> shows = svc.listShows();
            assertEquals(3, shows.size());
            ShowInfo show1 = shows.stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
            ShowInfo show2 = shows.stream().filter(s -> s.showId() == 2).findFirst().orElseThrow();
            ShowInfo show3 = shows.stream().filter(s -> s.showId() == 3).findFirst().orElseThrow();
            assertEquals(1, show1.movieId());
            assertEquals(1, show1.theaterId());
            assertEquals(1, show2.movieId());
            assertEquals(1, show2.theaterId());
            assertEquals(2, show3.movieId());
            assertEquals(1, show3.theaterId());

            // 2. Verify backward-compatible DTO constructors inside Felix runtime
            ShowInfo legacyShow = new ShowInfo(99, "Legacy Movie", "Legacy Hall", show1.showDateTime(), 12L, List.of());
            assertEquals(0, legacyShow.movieId());
            assertEquals(0, legacyShow.theaterId());

            CheckoutReceipt legacy18 = new CheckoutReceipt(
                    "BMS-L18", "HOLD-L18", 1, 1, "Dune: Part Two", List.of("1A"),
                    new BigDecimal("18.00"), "None", new BigDecimal("0.00"), false, null, new BigDecimal("0.00"),
                    new BigDecimal("18.00"), "CARD", "SIM-L18", "SANDBOX", "QR", "CONFIRMED");
            assertNull(legacy18.createdAt());
            assertNull(legacy18.cancelledAt());

            CheckoutReceipt legacy20 = new CheckoutReceipt(
                    "BMS-L20", "HOLD-L20", 1, 1, "Dune: Part Two", List.of("1A"),
                    new BigDecimal("18.00"), "None", new BigDecimal("0.00"), false, null, new BigDecimal("0.00"),
                    0, new BigDecimal("0.00"),
                    new BigDecimal("18.00"), "CARD", "SIM-L20", "SANDBOX", "QR", "CONFIRMED");
            assertNull(legacy20.createdAt());
            assertNull(legacy20.cancelledAt());

            CancelReceipt legacy11 = new CancelReceipt(
                    "BMS-C11", "CANCELLED", 48L, ">=24h", 80, false,
                    new BigDecimal("18.00"), new BigDecimal("14.40"), "REF-11", List.of("1A"), true);
            assertNull(legacy11.cancelledAt());

            // 3. Checkout populates createdAt (non-null) and cancelledAt (null) in both
            // receipt and listBookings()
            LocalDateTime beforeCheckout = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(1);
            SeatHoldDto hold1 = svc.createSeatHold(1, 1, List.of("1A"), 60L);
            CheckoutReceipt receipt1 = svc.checkout(hold1.holdToken(), "CARD", "VISA-4242", null, Map.of(), 0);
            LocalDateTime afterCheckout = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(1);

            assertNotNull(receipt1.createdAt());
            assertFalse(receipt1.createdAt().isBefore(beforeCheckout));
            assertFalse(receipt1.createdAt().isAfter(afterCheckout));
            assertNull(receipt1.cancelledAt());

            CheckoutReceipt listedBeforeCancel = svc.listBookings().stream()
                    .filter(b -> b.bookingReference().equals(receipt1.bookingReference()))
                    .findFirst().orElseThrow();
            assertEquals(receipt1.createdAt(), listedBeforeCancel.createdAt());
            assertNull(listedBeforeCancel.cancelledAt());

            // 4. updateShowDateTime validation & missing-show handling
            IllegalArgumentException nullEx = assertThrows(IllegalArgumentException.class,
                    () -> svc.updateShowDateTime(1, null));
            assertTrue(nullEx.getMessage().contains("INVALID_SHOW_DATETIME"));
            assertFalse(svc.updateShowDateTime(999, LocalDateTime.now().plusHours(12)));

            // 5. Reschedule Show #1 (+48h -> +6h 5m) with sub-microsecond nanos: truncates
            // to MICROS without rounding across boundaries,
            // and listShows() + cancelBooking() refund tier (80% -> 50%) update immediately
            LocalDateTime rawMovedShow1Time = LocalDateTime.now().plusHours(6).plusMinutes(5).withNano(999_999_900);
            LocalDateTime movedShow1Time = rawMovedShow1Time.truncatedTo(ChronoUnit.MICROS);
            assertTrue(svc.updateShowDateTime(1, rawMovedShow1Time));
            ShowInfo show1Updated = svc.listShows().stream().filter(s -> s.showId() == 1).findFirst().orElseThrow();
            assertEquals(movedShow1Time, show1Updated.showDateTime());
            assertEquals(6L, show1Updated.hoursUntilShow());

            LocalDateTime beforeCancel = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(1);
            CancelReceipt cancel1 = svc.cancelBooking(receipt1.bookingReference(), "Post-reschedule cancel");
            LocalDateTime afterCancel = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(1);

            assertEquals(50, cancel1.refundPercent(), "Rescheduled Show #1 (+6h) must use 50% refund tier immediately");
            assertEquals(0, new BigDecimal("9.00").compareTo(cancel1.refundAmount()));
            assertNotNull(cancel1.cancelledAt());
            assertFalse(cancel1.cancelledAt().isBefore(beforeCancel));
            assertFalse(cancel1.cancelledAt().isAfter(afterCancel));

            CheckoutReceipt listedAfterCancel = svc.listBookings().stream()
                    .filter(b -> b.bookingReference().equals(receipt1.bookingReference()))
                    .findFirst().orElseThrow();
            assertEquals("CANCELLED", listedAfterCancel.status());
            assertEquals(receipt1.createdAt(), listedAfterCancel.createdAt());
            assertEquals(cancel1.cancelledAt(), listedAfterCancel.cancelledAt());

            // 6. Reverse direction: reschedule Show #3 (+1h -> +48h 5m) shifts 0% tier to
            // 80% tier immediately
            SeatHoldDto hold3 = svc.createSeatHold(1, 3, List.of("1B"), 60L);
            CheckoutReceipt receipt3 = svc.checkout(hold3.holdToken(), "FPX", "FPX-MBB", null, Map.of(), 0);
            LocalDateTime movedShow3Time = LocalDateTime.now().plusHours(48).plusMinutes(5)
                    .truncatedTo(ChronoUnit.MICROS);
            assertTrue(svc.updateShowDateTime(3, movedShow3Time));

            CancelReceipt cancel3 = svc.cancelBooking(receipt3.bookingReference(), "Post-reschedule 80% tier");
            assertEquals(80, cancel3.refundPercent(),
                    "Rescheduled Show #3 (+48h) must use 80% refund tier immediately");
            assertEquals(0, new BigDecimal("14.40").compareTo(cancel3.refundAmount()));
            assertNotNull(cancel3.cancelledAt());

            // 6b. Cinema-initiated cancellation (100% refund) also populates cancelledAt on
            // CancelReceipt & listBookings()
            SeatHoldDto hold2 = svc.createSeatHold(1, 2, List.of("1C"), 60L);
            CheckoutReceipt receipt2 = svc.checkout(hold2.holdToken(), "EWALLET", "TNG-88", null, Map.of(), 0);
            CancelReceipt cinemaCancel = svc.cancelBooking(receipt2.bookingReference(), "Cinema operational cancel",
                    true);
            assertTrue(cinemaCancel.cinemaInitiated());
            assertEquals(100, cinemaCancel.refundPercent());
            assertNotNull(cinemaCancel.cancelledAt());
            CheckoutReceipt listedCinemaCancel = svc.listBookings().stream()
                    .filter(b -> b.bookingReference().equals(receipt2.bookingReference()))
                    .findFirst().orElseThrow();
            assertEquals(cinemaCancel.cancelledAt(), listedCinemaCancel.cancelledAt());

            // 7. Bundle hot-restart preserves updated show_datetime, movieId/theaterId,
            // createdAt, and cancelledAt in H2
            Bundle m4Bundle = findBundle("com.group6.bms.osgi.module4-booking");
            assertNotNull(m4Bundle);
            m4Bundle.stop();
            m4Bundle.start();
            BookingLifecycleService rebound = awaitService(BookingLifecycleService.class, 5000);
            assertNotNull(rebound);

            ShowInfo show1AfterRestart = rebound.listShows().stream().filter(s -> s.showId() == 1).findFirst()
                    .orElseThrow();
            assertEquals(1, show1AfterRestart.movieId());
            assertEquals(1, show1AfterRestart.theaterId());
            assertEquals(movedShow1Time, show1AfterRestart.showDateTime());

            CheckoutReceipt bookingAfterRestart = rebound.listBookings().stream()
                    .filter(b -> b.bookingReference().equals(receipt1.bookingReference()))
                    .findFirst().orElseThrow();
            assertEquals(receipt1.createdAt(), bookingAfterRestart.createdAt());
            assertEquals(cancel1.cancelledAt(), bookingAfterRestart.cancelledAt());
        });
    }

    // =====================================================================
    // Module 2 (Elysia Yung Shi Xi, 23004935): real module2-hall bundle working
    // live with Module 4
    // =====================================================================

    @Test
    void module2HallBundleWorksLiveWithModule4InsideOsgi() throws Exception {
        stopModule5Bundle(); // with Module 5 running, Module 2 asks for a staff user id (tested in
                             // Module5AuthLoyaltyIT)
        // 1. Bundle is ACTIVE and strictly encapsulated (exports nothing,
        // implementation is private)
        Bundle m2Bundle = findBundle("com.group6.bms.osgi.module2-hall");
        assertNotNull(m2Bundle, "module2-hall must be deployed");
        assertEquals(Bundle.ACTIVE, m2Bundle.getState());
        try (JarFile jf = new JarFile(findJar("module2-hall").toFile())) {
            Manifest mf = jf.getManifest();
            String exports = mf.getMainAttributes().getValue("Export-Package");
            assertTrue(exports == null || exports.isBlank(),
                    "module2-hall MUST NOT export packages, found: " + exports);
            assertNotNull(jf.getJarEntry("com/group6/bms/module2/internal/HallOperationsServiceImpl.class"));
            String provides = mf.getMainAttributes().getValue("Provide-Capability");
            assertNotNull(provides);
            assertTrue(provides.contains("com.group6.bms.api.module2.HallOperationsService"),
                    "Must provide HallOperationsService capability");

            // Verify every DS <reference> in both Module 2 components declares OPTIONAL
            // (0..1) + DYNAMIC + GREEDY
            JarEntry svcDs = jf.getJarEntry("OSGI-INF/com.group6.bms.module2.internal.HallOperationsServiceImpl.xml");
            assertNotNull(svcDs, "DS component XML must exist for HallOperationsServiceImpl");
            String svcXml = new String(jf.getInputStream(svcDs).readAllBytes(), StandardCharsets.UTF_8);
            List<String> svcRefLines = Arrays.stream(svcXml.split("\\R"))
                    .filter(line -> line.contains("<reference"))
                    .toList();
            assertEquals(3, svcRefLines.size(),
                    "HallOperationsServiceImpl should declare exactly 3 DS <reference> elements");
            for (String iface : List.of(
                    "com.group6.bms.api.module3.NotificationAnalyticsService",
                    "com.group6.bms.api.module4.BookingLifecycleService",
                    "com.group6.bms.api.module5.AuthLoyaltyService")) {
                String refLine = svcRefLines.stream()
                        .filter(line -> line.contains("interface=\"" + iface + "\""))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("M2 DS XML missing <reference> for " + iface));
                assertTrue(refLine.contains("cardinality=\"0..1\""), iface + " must be OPTIONAL (0..1): " + refLine);
                assertTrue(refLine.contains("policy=\"dynamic\""), iface + " must be DYNAMIC: " + refLine);
                assertTrue(refLine.contains("policy-option=\"greedy\""), iface + " must be GREEDY: " + refLine);
            }
            JarEntry cmdDs = jf.getJarEntry("OSGI-INF/com.group6.bms.module2.internal.HallOperationsCommands.xml");
            assertNotNull(cmdDs, "DS component XML must exist for HallOperationsCommands");
            String cmdXml = new String(jf.getInputStream(cmdDs).readAllBytes(), StandardCharsets.UTF_8);
            List<String> cmdRefLines = Arrays.stream(cmdXml.split("\\R"))
                    .filter(line -> line.contains("<reference"))
                    .toList();
            assertEquals(2, cmdRefLines.size(),
                    "HallOperationsCommands should declare exactly 2 DS <reference> elements");
            for (String iface : List.of(
                    "com.group6.bms.module2.internal.HallAdminOperations",
                    "org.osgi.service.cm.ConfigurationAdmin")) {
                String refLine = cmdRefLines.stream()
                        .filter(line -> line.contains("interface=\"" + iface + "\""))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("M2 CLI DS XML missing <reference> for " + iface));
                assertTrue(refLine.contains("cardinality=\"0..1\""), iface + " must be OPTIONAL (0..1): " + refLine);
                assertTrue(refLine.contains("policy=\"dynamic\""), iface + " must be DYNAMIC: " + refLine);
                assertTrue(refLine.contains("policy-option=\"greedy\""), iface + " must be GREEDY: " + refLine);
            }
        }
        Bundle demoCliBundle = findBundle("com.group6.bms.osgi.demo-cli");
        assertThrows(ClassNotFoundException.class,
                () -> demoCliBundle.loadClass("com.group6.bms.module2.internal.HallOperationsServiceImpl"),
                "OSGi classloader isolation must hide Module 2's private implementation");

        HallOperationsService m2 = awaitModule2Service(5000);
        BookingLifecycleService m4 = awaitService(BookingLifecycleService.class, 5000);
        assertNotNull(m2, "HallOperationsService must be registered by module2-hall");
        assertNotNull(m4);
        Object m2Cli = awaitServiceByFilter("(osgi.command.scope=m2)", 5000);
        assertNotNull(m2Cli, "m2: Gogo commands must be registered");

        // 2. M2.2 + Gap 7: a seat blocked by Module 2 is refused by Module 4
        Map<String, Object> blocked = m2.updateSeatBlockStatus(1, List.of("2F"), "MAINTENANCE", true);
        assertEquals("BLOCKED", blocked.get("action"));
        IllegalStateException blockedEx = assertThrows(IllegalStateException.class,
                () -> m4.createSeatHold(1, 1, List.of("2F"), 60L));
        assertTrue(blockedEx.getMessage().contains("SEAT_BLOCKED"));

        // 3. M2.3 + Link 2: Module 4 charges Module 2's dynamic price
        BigDecimal expected = m2.calculateDynamicPrice(1, "1A", LocalDateTime.now());
        SeatHoldDto pricedHold = m4.createSeatHold(1, 1, List.of("1A"), 60L);
        assertEquals(0, expected.compareTo(pricedHold.seatSubtotal()),
                "Module 4 hold must use Module 2 price " + expected + ", got " + pricedHold.seatSubtotal());
        m4.releaseSeatHold(pricedHold.holdToken());

        // 4. M2.4: cancelling a show refunds its bookings 100% through Module 4 and
        // stops further sales
        SeatHoldDto hold = m4.createSeatHold(5, 2, List.of("1C"), 60L);
        CheckoutReceipt receipt = m4.checkout(hold.holdToken(), "CARD", "VISA-4242", null, Map.of(), 0);
        assertEquals(List.of(receipt.bookingReference()), m2.detectAffectedBookings(2));
        m2Cli.getClass().getMethod("cancel", int.class, String.class).invoke(m2Cli, 2, "Projector failure");
        CheckoutReceipt after = m4.listBookings().stream()
                .filter(b -> b.bookingReference().equals(receipt.bookingReference())).findFirst().orElseThrow();
        assertEquals("CANCELLED", after.status(), "Module 2 must cancel the booking through Module 4");
        assertTrue(m2.detectAffectedBookings(2).isEmpty());
        assertTrue(m2.isSeatBlocked(2, "1D"), "every seat of a cancelled show counts as blocked");
        IllegalStateException cancelledEx = assertThrows(IllegalStateException.class,
                () -> m4.createSeatHold(5, 2, List.of("1D"), 60L));
        assertTrue(cancelledEx.getMessage().contains("SEAT_BLOCKED"));

        // 5. M2.5: occupancy is available through the shared contract
        assertTrue(m2.calculateHallOccupancyRate(1) >= 0.0);

        // 6. Hot-unplug Module 2: Module 4 keeps working (seat 2F sells at base price
        // RM 28)
        m2Bundle.stop();
        assertFalse(module2ServiceRegistered(), "HallOperationsService must be unregistered when module2-hall stops");
        SeatHoldDto noM2Hold = m4.createSeatHold(1, 1, List.of("2F"), 60L);
        assertEquals(0, new BigDecimal("28.00").compareTo(noM2Hold.seatSubtotal()));
        m4.releaseSeatHold(noM2Hold.holdToken());

        // 7. Hot-restart Module 2: it rebinds and its data (the 2F block) is still
        // there
        m2Bundle.start();
        HallOperationsService rebound = awaitModule2Service(5000);
        assertNotNull(rebound, "HallOperationsService must come back when module2-hall restarts");
        assertTrue(awaitTrue(() -> rebound.isSeatBlocked(1, "2F"), 3000));
        long deadline = System.currentTimeMillis() + 3000;
        boolean refused = false;
        while (!refused && System.currentTimeMillis() < deadline) {
            try {
                SeatHoldDto h = m4.createSeatHold(1, 1, List.of("2F"), 60L);
                m4.releaseSeatHold(h.holdToken());
                Thread.sleep(50); // Module 4 has not rebound Module 2 yet
            } catch (IllegalStateException ex) {
                refused = ex.getMessage().contains("SEAT_BLOCKED");
            }
        }
        assertTrue(refused, "after restart Module 4 must rebind Module 2 and refuse blocked seat 2F again");

        // 8. Live ConfigAdmin change through m2:reconfig: dynamic pricing off -> base
        // price, re-enable -> original dynamic price,
        // then discount update -> strictly lower non-base price, all without bundle
        // restart.
        // Use an early-bird booking timestamp (now - 2 days => 3-4 days before Show #1
        // at now + 48h) so the
        // pre-reconfig price strictly differs from base RM 18.00 across all 4 day/hour
        // regimes.
        LocalDateTime earlyBirdTime = LocalDateTime.now().minusDays(2);
        BigDecimal dynamicBefore = rebound.calculateDynamicPrice(1, "1B", earlyBirdTime);
        assertNotEquals(0, new BigDecimal("18.00").compareTo(dynamicBefore),
                "Pre-reconfig dynamic price must differ from base RM 18.00 on every day/hour, got " + dynamicBefore);
        Object cliAfterRestart = awaitServiceByFilter("(osgi.command.scope=m2)", 5000);
        cliAfterRestart.getClass().getMethod("reconfig", String.class, String.class)
                .invoke(cliAfterRestart, "dynamicPricingEnabled", "false");
        assertTrue(awaitTrue(() -> new BigDecimal("18.00")
                .compareTo(rebound.calculateDynamicPrice(1, "1B", earlyBirdTime)) == 0, 3000),
                "ConfigAdmin @Modified must switch Module 2 pricing off live");
        // Re-enable dynamic pricing first and prove live restoration to dynamicBefore
        // before changing discount
        cliAfterRestart.getClass().getMethod("reconfig", String.class, String.class)
                .invoke(cliAfterRestart, "dynamicPricingEnabled", "true");
        assertTrue(awaitTrue(() -> dynamicBefore
                .compareTo(rebound.calculateDynamicPrice(1, "1B", earlyBirdTime)) == 0, 3000),
                "ConfigAdmin @Modified must re-enable Module 2 dynamic pricing live");
        // Then increase early-bird discount from 10% to 25% and verify strictly lower
        // non-base price live
        cliAfterRestart.getClass().getMethod("reconfig", String.class, String.class)
                .invoke(cliAfterRestart, "earlyBirdDiscountPercent", "25");
        assertTrue(awaitTrue(() -> {
            BigDecimal p = rebound.calculateDynamicPrice(1, "1B", earlyBirdTime);
            return dynamicBefore.compareTo(p) > 0 && new BigDecimal("18.00").compareTo(p) != 0;
        }, 3000),
                "ConfigAdmin @Modified must apply updated earlyBirdDiscountPercent=25 live");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private void withModule2Stopped(ThrowingRunnable body) throws Exception {
        stopModule2Bundle();
        try {
            body.run();
        } finally {
            restoreModule2Bundle();
        }
    }

    /**
     * These tests check Module 4 and 2 without Module 5, or with their own Module 5
     * stub, so the real bundle is stopped.
     */
    private void stopModule5Bundle() throws Exception {
        findBundle("com.group6.bms.osgi.module5-auth-loyalty").stop();
        assertNull(ctx.getServiceReference(AuthLoyaltyService.class),
                "AuthLoyaltyService must be gone once module5-auth-loyalty stops");
    }

    private void restoreModule2Bundle() throws Exception {
        Bundle m2 = findBundle("com.group6.bms.osgi.module2-hall");
        if (m2 != null && m2.getState() != Bundle.ACTIVE) {
            m2.start();
        }
    }

    private boolean awaitTrue(java.util.function.BooleanSupplier condition, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    /**
     * Module 2 change (Elysia Yung Shi Xi): the real module2-hall bundle is now
     * deployed. Tests that check
     * Module 4's base prices or use their own Module 2 stub stop it first (OSGi
     * hot-unplug), so Module 4
     * runs exactly as before. The live Module 4 + Module 2 behaviour is tested in
     * module2HallBundleWorksLiveWithModule4InsideOsgi.
     */
    private void stopModule2Bundle() throws Exception {
        Bundle m2 = findBundle("com.group6.bms.osgi.module2-hall");
        if (m2 != null && m2.getState() == Bundle.ACTIVE) {
            m2.stop();
        }
        assertFalse(module2ServiceRegistered(),
                "HallOperationsService must be unregistered once module2-hall is stopped");
    }

    /**
     * Module 2's component is registered as HallOperationsService AND its private
     * HallAdminOperations
     * (used by its own m2: Gogo commands). This test runs outside Felix with the
     * module2-hall jar on its
     * plain classpath, so it sees a different copy of the private class and Felix's
     * class-space check
     * hides the service from ctx.getServiceReference(Class). Real bundles (Module
     * 4, demo-cli) cannot see
     * the private class at all, so they bind normally. Here we look the service up
     * without that check,
     * the same way the Gogo command services are found with awaitServiceByFilter.
     */
    private HallOperationsService awaitModule2Service(long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ServiceReference<?>[] refs = ctx.getAllServiceReferences(HallOperationsService.class.getName(), null);
            if (refs != null && refs.length > 0) {
                Object svc = ctx.getService(refs[0]);
                if (svc != null)
                    return (HallOperationsService) svc;
            }
            Thread.sleep(50);
        }
        return null;
    }

    private boolean module2ServiceRegistered() throws Exception {
        ServiceReference<?>[] refs = ctx.getAllServiceReferences(HallOperationsService.class.getName(), null);
        return refs != null && refs.length > 0;
    }

    private DataSource openOsgiH2DataSource() throws Exception {
        Bundle h2Bundle = null;
        for (Bundle b : ctx.getBundles()) {
            if (b.getSymbolicName() != null && b.getSymbolicName().toLowerCase(Locale.ROOT).contains("h2")) {
                h2Bundle = b;
                break;
            }
        }
        assertNotNull(h2Bundle, "Embedded H2 OSGi bundle must be installed");
        Class<?> dsClass = h2Bundle.loadClass("org.h2.jdbcx.JdbcDataSource");
        Object ds = dsClass.getDeclaredConstructor().newInstance();
        dsClass.getMethod("setURL", String.class).invoke(ds, "jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1");
        dsClass.getMethod("setUser", String.class).invoke(ds, "sa");
        dsClass.getMethod("setPassword", String.class).invoke(ds, "");
        return (DataSource) ds;
    }

    /** Without this, Module 4 would stay bound to the real Module 1 instead of having none or using a test's stub. */
    private void stopRealModule1() throws Exception {
        findBundle("com.group6.bms.osgi.module1-discovery").stop();
        assertNull(ctx.getServiceReference(MovieDiscoveryService.class), "The real Module 1 must be gone");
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
                if (svc != null)
                    return svc;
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
                if (svc != null)
                    return svc;
            }
            Thread.sleep(50);
        }
        return null;
    }

    // Module 3 bundle isolation helpers - Lim Qian Hui
    private void stopModule3Bundle() throws Exception {

        Bundle m3Bundle = findBundle(
                "com.group6.bms.osgi.module3-notifications");

        assertNotNull(m3Bundle,
                "Module 3 bundle must be deployed");

        if (m3Bundle.getState() == Bundle.ACTIVE) {
            m3Bundle.stop();
        }

        assertNotEquals(Bundle.ACTIVE, m3Bundle.getState(),
                "Module 3 bundle must be stopped");
    }

    private void restoreModule3Bundle() throws Exception {

        Bundle m3Bundle = findBundle(
                "com.group6.bms.osgi.module3-notifications");

        assertNotNull(m3Bundle);

        if (m3Bundle.getState() != Bundle.ACTIVE) {
            m3Bundle.start();
        }

        assertNotNull(
                awaitService(NotificationAnalyticsService.class, 5000),
                "Module 3 service must be restored after restart");
    }

    private void withModule3Stopped(
            ThrowingRunnable body) throws Exception {

        stopModule3Bundle();

        try {
            body.run();
        } finally {
            restoreModule3Bundle();
        }
    }
}
