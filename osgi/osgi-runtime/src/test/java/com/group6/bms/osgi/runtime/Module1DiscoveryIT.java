package com.group6.bms.osgi.runtime;

import com.group6.bms.api.dto.BookingModels.SeatHoldDto;
import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Module 1 (Abdul Hafiz, 22001157) inside a real Felix container, with the real Module 2 and 4 bundles.
 * Modules 3 and 5 are left out, and tests that need them register a stand-in service.
 * Every test starts a new container with its own data folder, so no data is shared.
 */
class Module1DiscoveryIT {

    private static final int CUSTOMER = 1;
    private static final int CHILD = 3;
    private static final int NEW_CUSTOMER = 999;
    private static final int DUNE = 1;
    private static final int INTERSTELLAR = 2;
    private static final int STAR_HARBOUR = 3;
    private static final int ORBIT_OF_ASH = 4;
    private static final int THE_QUIET_HOUSE = 5;
    private static final int PAPER_KITES = 7;
    private static final int COMET_RIDERS = 11;
    private static final int INTERSTELLAR_SHOW = 3;

    @TempDir
    private Path storageDir;
    private Framework framework;
    private BundleContext ctx;
    private MovieDiscoveryService module1;
    private int starts;

    @BeforeEach
    void startFelixWithTwoKnownAges() throws Exception {
        startFelix();
        setAge(CUSTOMER, 22);
        setAge(CHILD, 11);
    }

    private void startFelix() throws Exception {
        framework = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow().newFramework(Map.of(
                Constants.FRAMEWORK_STORAGE, storageDir.resolve("cache" + starts++).toString(), // a new cache every start
                "bms.module5.data.dir", dataFolder().toString(), // the same data every start
                // Share the API with the bundles so the tests can call the services directly.
                Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                "com.group6.bms.api.dto;version=\"1.0.0\",com.group6.bms.api.module1;version=\"1.0.0\","
                        + "com.group6.bms.api.module2;version=\"1.0.0\",com.group6.bms.api.module3;version=\"1.0.0\","
                        + "com.group6.bms.api.module4;version=\"1.0.0\",com.group6.bms.api.module5;version=\"1.0.0\","
                        + "org.osgi.service.cm;version=\"1.6.1\"",
                "gosh.args", "--nointeractive"));
        framework.start();
        ctx = framework.getBundleContext();
        List<Bundle> bundles = new ArrayList<>();
        try (var jars = Files.list(Path.of(System.getProperty("felix.bundle.dir", "target/felix-dist/bundle")))) {
            for (Path jar : jars.sorted().toList()) {
                // The real Modules 3 and 5 are left out because these tests use stand-ins for them.
                if (!jar.getFileName().toString().matches("module[35]-.*")) {
                    bundles.add(ctx.installBundle(jar.toUri().toString()));
                }
            }
        }
        for (Bundle bundle : bundles) {
            bundle.start();
        }
        module1 = service(MovieDiscoveryService.class);
    }

    @AfterEach
    void stopFelix() throws Exception {
        framework.stop();
        framework.waitForStop(10_000);
    }

    @Test
    void implementationIsHiddenFromOtherBundles() {
        assertNull(bundle("module1-discovery").getHeaders().get(Constants.EXPORT_PACKAGE));
        assertThrows(ClassNotFoundException.class, () -> bundle("demo-cli")
                .loadClass("com.group6.bms.module1.internal.MovieDiscoveryServiceImpl"));
    }

    // M1.1

    @Test
    void tcM101_searchRanksByMatchScore() {
        List<Map<String, Object>> movies = module1.searchMovies("scifiction", "english", 8.0, "now_showing");
        assertEquals(List.of("Interstellar IMAX", "Dune: Part Two", "Star Harbour", "Orbit of Ash", "Comet Riders"),
                values(movies, "movieName"));
        assertEquals(List.of(100.0, 100.0, 90.0, 70.0, 70.0), values(movies, "matchScore"));
    }

    @Test
    void tcM102_searchRelaxesLeastImportantFiltersFirst() {
        Map<String, Object> found = module1.searchAndRank("ROMANTIC", "TAMIL", 8.0, "COMING_SOON");
        assertEquals(List.of("minRating", "releaseStatus", "language"), found.get("relaxedFilters"));
        assertEquals(List.of("Paper Kites"), values(movies(found), "movieName"));
    }

    @Test
    void tcM103_searchNoMatchNoFiltersAndInvalidFilter() {
        Map<String, Object> none = module1.searchAndRank("ANIME", null, null, null);
        assertEquals("NO_MATCH", none.get("result"));
        assertEquals(List.of(), none.get("movies"));

        List<Object> all = values(module1.searchMovies(null, null, null, null), "movieName");
        assertEquals(11, all.size());
        assertFalse(all.contains("Ocean Archive"), "Movies that have ended are left out");

        assertError("INVALID_FILTER", () -> module1.searchMovies("WESTERN", null, null, null));
        assertError("INVALID_FILTER", () -> module1.searchMovies(null, null, 11.0, null));
        assertError("INVALID_FILTER", () -> module1.searchMovies(null, null, null, "SOON"));
    }

    // M1.2

    @Test
    void tcM104_105_reviewAcceptedOnceAndRatingRecalculated() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1A");
        setClock(6);
        Map<String, Object> review = module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 10, "Great");
        assertEquals(9.0, review.get("oldRating"));
        assertEquals(9.17, review.get("newRating"));
        assertEquals(1, review.get("reviewCount"));

        assertError("DUPLICATE_REVIEW", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 1, null));
        assertEquals(9.17, module1.searchMovies(null, null, null, null).get(0).get("rating"));
    }

    @Test
    void tcM106_cancelledBookingCannotReview() throws Exception {
        String reference = book(CUSTOMER, INTERSTELLAR_SHOW, "1B");
        service(BookingLifecycleService.class).cancelBooking(reference, "Changed plans");
        setClock(6);
        assertError("NOT_VERIFIED_VIEWER", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 8, null));
    }

    @Test
    void tcM107_reviewBeforeShowEndsOrWithBadScoreIsRejected() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1C");
        assertError("SHOW_NOT_ENDED", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 8, null));
        assertError("INVALID_SCORE", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 11, null));
        assertError("NOT_VERIFIED_VIEWER", () -> module1.submitVerifiedReview(CUSTOMER, DUNE, 8, null));
    }

    @Test
    void tcM114_module1KeepsWorkingWhileModule4IsStoppedAndRecovers() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1D");
        setClock(6);

        bundle("module4-booking").stop();
        assertError("BOOKING_SERVICE_UNAVAILABLE", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 10, null));
        Map<String, Object> top = module1.recommendMovies(CUSTOMER, 5).get(0);
        assertEquals("Interstellar IMAX", top.get("movieName"));
        assertEquals("Top rated (watch history unavailable)", top.get("reason"));

        bundle("module4-booking").start();
        service(BookingLifecycleService.class);
        assertEquals("You watched 1 SCIFICTION movie(s)", module1.recommendMovies(CUSTOMER, 5).get(0).get("reason"));
        assertEquals(9.17, module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 10, null).get("newRating"));
    }

    // M1.3

    @Test
    void tcM108_newCustomerGetsTopRated() {
        List<Map<String, Object>> movies = module1.recommendMovies(CUSTOMER, 5);
        assertEquals(List.of("Interstellar IMAX", "Dune: Part Two", "Iron Monsoon", "Orbit of Ash", "Little Comet"),
                values(movies, "movieName"));
        assertEquals(List.of(90.0, 88.0, 83.0, 81.0, 80.0), values(movies, "score"));
        movies.forEach(m -> assertEquals("Top rated", m.get("reason")));
    }

    @Test
    void tcM109_recommendationsFollowWatchHistory() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1E");
        setClock(6);
        List<Map<String, Object>> movies = module1.recommendMovies(CUSTOMER, 5);
        assertEquals(List.of("Dune: Part Two", "Comet Riders", "Star Harbour", "Orbit of Ash", "Little Comet"),
                values(movies, "movieName"));
        assertEquals(List.of(96.4, 93.4, 92.2, 74.3, 44.0), values(movies, "score"));
        assertEquals("You watched 1 SCIFICTION movie(s)", movies.get(0).get("reason"));
    }

    @Test
    void tcM110_childNeverGetsMoviesRated16Or18() {
        List<Map<String, Object>> movies = module1.recommendMovies(CHILD, 20);
        assertFalse(movies.isEmpty());
        for (Map<String, Object> movie : movies) {
            assertTrue(List.of("U", "P12").contains(movie.get("ageRating")), movie.toString());
            assertEquals("P12".equals(movie.get("ageRating")), movie.get("guardianRequired"));
        }
    }

    @Test
    void recommendationsFallBackToTopRatedWhenModule4Fails() throws Exception {
        bundle("module4-booking").stop();
        ctx.registerService(BookingLifecycleService.class, standIn(BookingLifecycleService.class, () -> {
            throw new IllegalStateException("Failed to list bookings");
        }), null);
        assertNotNull(ctx.getServiceReference(BookingLifecycleService.class));
        Map<String, Object> top = module1.recommendMovies(CUSTOMER, 5).get(0);
        assertEquals("Interstellar IMAX", top.get("movieName"));
        assertEquals("Top rated (watch history unavailable)", top.get("reason"));
    }

    // M1.4

    @Test
    void tcM111_alertIsSentOnlyOnce() throws Exception {
        AtomicInteger delivered = new AtomicInteger();
        ctx.registerService(NotificationAnalyticsService.class, standIn(NotificationAnalyticsService.class, () -> {
            delivered.incrementAndGet();
            return Map.of();
        }), null);

        assertEquals(true, module1.manageWatchlist(CUSTOMER, COMET_RIDERS, true).get("alertOn"));
        assertError("ALREADY_IN_WATCHLIST", () -> module1.manageWatchlist(CUSTOMER, COMET_RIDERS, true));
        assertEquals(false, module1.manageWatchlist(CUSTOMER, STAR_HARBOUR, true).get("alertOn"), "Already showing");
        assertAlerts(0, 0, 0);

        setClock(6);
        assertAlerts(1, 0, 0);
        assertAlerts(0, 0, 1);
        module1.manageWatchlist(CUSTOMER, COMET_RIDERS, false);
        assertError("NOT_IN_WATCHLIST", () -> module1.manageWatchlist(CUSTOMER, COMET_RIDERS, false));
        assertEquals(1, delivered.get());
    }

    @Test
    void tcM112_alertIsStoredWhenModule3IsMissingOrFailsAndSentLater() throws Exception {
        module1.manageWatchlist(CUSTOMER, COMET_RIDERS, true);
        setClock(6);
        assertAlerts(0, 1, 0);

        AtomicInteger delivered = new AtomicInteger();
        AtomicBoolean down = new AtomicBoolean(true);
        ctx.registerService(NotificationAnalyticsService.class, standIn(NotificationAnalyticsService.class, () -> {
            if (down.get()) {
                throw new IllegalStateException("Module 3 is down");
            }
            delivered.incrementAndGet();
            return Map.of();
        }), null);
        module1.manageWatchlist(2, COMET_RIDERS, true); // already showing, so nothing to wait for
        setClock(0);
        module1.manageWatchlist(CHILD, COMET_RIDERS, true);
        setClock(6);
        assertAlerts(0, 2, 0); // customer 1's stored alert is tried again, plus the child's new one

        down.set(false);
        assertAlerts(2, 0, 0);
        assertAlerts(0, 0, 2);
        assertEquals(2, delivered.get());
    }

    @Test
    void alertsNeedStaffRoleOnceModule5IsRunning() {
        AtomicInteger staff = new AtomicInteger(0);
        ctx.registerService(AuthLoyaltyService.class, standIn(AuthLoyaltyService.class, () -> staff.get() == 1), null);
        assertError("STAFF_ID_REQUIRED", () -> module1.sendNowShowingAlerts(null));
        assertError("ACCESS_DENIED", () -> module1.sendNowShowingAlerts(CUSTOMER));
        staff.set(1);
        assertEquals(0, module1.sendNowShowingAlerts(CUSTOMER).get("sent"));
    }

    // M1.5

    @Test
    void tcM113_ageTable() throws Exception {
        int unrated = 100;
        sql("INSERT INTO movies SELECT ?, 'Unrated', genre, language, 0, 90, NULL, release_date, showing_until FROM movies WHERE id = 1", unrated);
        String allowed = "ALLOWED";
        String guardian = "GUARDIAN_REQUIRED";
        String blocked = "BLOCKED";
        assertAge(11, allowed, guardian, blocked, blocked);
        assertAge(12, allowed, allowed, blocked, blocked);
        assertAge(15, allowed, allowed, blocked, blocked);
        assertAge(16, allowed, allowed, allowed, blocked);
        assertAge(17, allowed, allowed, allowed, blocked);
        assertAge(18, allowed, allowed, allowed, allowed);
        assertAge(null, allowed, guardian, blocked, blocked);
        assertAge(-1, allowed, guardian, blocked, blocked);
        assertAge(121, allowed, guardian, blocked, blocked);
    }

    @Test
    void module4AsksTheRealModule1BeforeHoldingSeats() throws Exception {
        assertError("USER_NOT_FOUND", () -> module1.checkAgeEligibility(0, DUNE));
        assertError("MOVIE_NOT_FOUND", () -> module1.checkAgeEligibility(CUSTOMER, 999));

        BookingLifecycleService module4 = service(BookingLifecycleService.class);
        sql("UPDATE movies SET age_rating = 'AGE_18' WHERE id = ?", INTERSTELLAR);
        assertError("AGE_NOT_ELIGIBLE", () -> module4.createSeatHold(CHILD, INTERSTELLAR_SHOW, List.of("1A"), 60L));
        assertEquals("ACTIVE", module4.createSeatHold(CHILD, 1, List.of("1A"), 60L).status(), "Dune is still P12");
    }

    /** Module 5 will register customers that Module 1 has never seen. They must still be able to book. */
    @Test
    void customerUnknownToModule1IsTreatedAsUnknownAge() throws Exception {
        assertEquals("AGE_UNKNOWN", module1.checkAgeEligibility(NEW_CUSTOMER, DUNE).get("reasonCode"));
        assertEquals("GUARDIAN_REQUIRED", module1.checkAgeEligibility(NEW_CUSTOMER, DUNE).get("decision"));
        assertEquals("BLOCKED", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("decision"));

        book(NEW_CUSTOMER, INTERSTELLAR_SHOW, "1A");
        setClock(6);
        assertEquals(9.17, module1.submitVerifiedReview(NEW_CUSTOMER, INTERSTELLAR, 10, null).get("newRating"));
        assertEquals("You watched 1 SCIFICTION movie(s)", module1.recommendMovies(NEW_CUSTOMER, 5).get(0).get("reason"));
    }

    /** Module 5 numbers new accounts 1, 2, 3..., so Module 1 must not have sample ages waiting under those numbers. */
    @Test
    void newAccountsDoNotStartWithAnAge() {
        for (int userId : List.of(2, 4, 5)) {
            assertEquals("AGE_UNKNOWN", module1.checkAgeEligibility(userId, THE_QUIET_HOUSE).get("reasonCode"), "User " + userId);
        }
    }

    @Test
    void savedAgesAreKeptWhenFelixRestarts() throws Exception {
        setAge(NEW_CUSTOMER, 30);
        stopFelix();
        startFelix();
        assertEquals("ALLOWED", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("decision"));
        assertEquals("UNDER_MINIMUM_AGE", module1.checkAgeEligibility(CHILD, THE_QUIET_HOUSE).get("reasonCode"));
    }

    /** An age saved too early would go to whoever registers with that ID later. */
    @Test
    void ageIsOnlySavedForAnAccountThatExists() throws Exception {
        Object commands = commands("m1");
        var setAge = commands.getClass().getMethod("setage", int.class, int.class);
        setAge.invoke(commands, NEW_CUSTOMER, 30); // Module 5 is missing, so the account cannot be checked
        var module5 = ctx.registerService(AuthLoyaltyService.class, standIn(AuthLoyaltyService.class, () -> false), null);
        setAge.invoke(commands, NEW_CUSTOMER, 30); // Module 5 does not know this account
        module5.unregister();
        assertEquals("AGE_UNKNOWN", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("reasonCode"));
    }

    @Test
    void module1StillRunsWithUnknownAgesWhenTheAgesFileCannotBeOpened() throws Exception {
        stopFelix();
        Files.writeString(dataFolder().resolve("module1-ages.mv.db"), "This is not a database. ".repeat(1000));
        startFelix();
        assertEquals(11, module1.searchMovies(null, null, null, null).size());
        setAge(CUSTOMER, 22); // refused
        assertEquals("AGE_UNKNOWN", module1.checkAgeEligibility(CUSTOMER, THE_QUIET_HOUSE).get("reasonCode"));
        assertEquals("BLOCKED", module1.checkAgeEligibility(CUSTOMER, THE_QUIET_HOUSE).get("decision"));
        book(CUSTOMER, INTERSTELLAR_SHOW, "1A");
    }

    @Test
    void customerAgeCanBeSetAndIsUsedByTheAgeCheck() throws Exception {
        setAge(NEW_CUSTOMER, 30);
        assertEquals("ALLOWED", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("decision"));
        setAge(NEW_CUSTOMER, 15);
        assertEquals("UNDER_MINIMUM_AGE", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("reasonCode"));

        setAge(NEW_CUSTOMER, 121); // refused, so the age stays 15
        assertEquals("UNDER_MINIMUM_AGE", module1.checkAgeEligibility(NEW_CUSTOMER, THE_QUIET_HOUSE).get("reasonCode"));
        assertError("USER_NOT_FOUND", () -> module1.checkAgeEligibility(0, DUNE));
    }

    // Modules 1, 2 and 4 together

    @Test
    void customerCannotReviewAShowThatModule2Cancelled() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1A");
        // Cancelling a show is not in the shared API, so use Module 2's own shell command.
        Object hallCommands = commands("m2");
        hallCommands.getClass().getMethod("cancel", int.class, String.class)
                .invoke(hallCommands, INTERSTELLAR_SHOW, "Projector failure");
        assertEquals("CANCELLED", service(BookingLifecycleService.class).listBookings().get(0).status());

        setClock(6);
        assertError("NOT_VERIFIED_VIEWER", () -> module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 8, null));
        assertEquals("Top rated", module1.recommendMovies(CUSTOMER, 5).get(0).get("reason"));
    }

    @Test
    void stoppingModule1LeavesModules2And4Working() throws Exception {
        bundle("module1-discovery").stop();
        assertNull(ctx.getServiceReference(MovieDiscoveryService.class));
        assertNull(ctx.getAllServiceReferences(null, "(osgi.command.scope=m1)"));
        book(CUSTOMER, INTERSTELLAR_SHOW, "1A");
        Object hallCommands = commands("m2");
        hallCommands.getClass().getMethod("block", int.class, String.class, String.class)
                .invoke(hallCommands, INTERSTELLAR_SHOW, "1B", "MAINTENANCE");
        assertError("SEAT_BLOCKED", () -> service(BookingLifecycleService.class)
                .createSeatHold(CUSTOMER, INTERSTELLAR_SHOW, List.of("1B"), 60L));

        bundle("module1-discovery").start();
        module1 = service(MovieDiscoveryService.class);
        setClock(6);
        assertEquals(9.17, module1.submitVerifiedReview(CUSTOMER, INTERSTELLAR, 10, null).get("newRating"));
    }

    // Helpers

    /** Checks one row of the age table: a customer of this age against U, P12, 16, 18 and unrated movies. */
    private void assertAge(Integer age, String u, String p12, String sixteen, String eighteen) throws Exception {
        sql("file:" + dataFolder().resolve("module1-ages"), "MERGE INTO customers KEY (id) VALUES (50, ?)", age);
        Map<Integer, String> expected = Map.of(PAPER_KITES, u, DUNE, p12, ORBIT_OF_ASH, sixteen,
                THE_QUIET_HOUSE, eighteen, 100, eighteen);
        expected.forEach((movieId, decision) -> {
            Map<String, Object> result = module1.checkAgeEligibility(50, movieId);
            assertEquals(decision, result.get("decision"), "Age " + age + ", movie " + movieId);
            assertEquals(!"BLOCKED".equals(decision), result.get("eligible"));
        });
    }

    private static void assertError(String errorCode, Executable call) {
        RuntimeException ex = assertThrows(RuntimeException.class, call);
        assertTrue(ex.getMessage().startsWith(errorCode + ": "), "Expected " + errorCode + " but got: " + ex.getMessage());
    }

    private void assertAlerts(int sent, int stored, int skipped) {
        assertEquals(Map.of("sent", sent, "stored", stored, "skipped", skipped), module1.sendNowShowingAlerts(null));
    }

    /** A service whose every method gives the same answer. */
    private static <T> T standIn(Class<T> type, java.util.function.Supplier<Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                method.getDeclaringClass() == Object.class ? method.invoke(answer, args) : answer.get()));
    }

    private String book(int userId, int showId, String seat) throws Exception {
        BookingLifecycleService module4 = service(BookingLifecycleService.class);
        SeatHoldDto hold = module4.createSeatHold(userId, showId, List.of(seat), null);
        return module4.checkout(hold.holdToken(), "CARD", "VISA-1234", null, Map.of()).bookingReference();
    }

    private Object commands(String scope) throws Exception {
        return ctx.getService(ctx.getAllServiceReferences(null, "(osgi.command.scope=" + scope + ")")[0]);
    }

    private Path dataFolder() {
        return storageDir.resolve("data");
    }

    /** Saves an age through the real m1:setage command, with a stand-in Module 5 that knows every account. */
    private void setAge(int userId, int age) throws Exception {
        var module5 = ctx.registerService(AuthLoyaltyService.class, standIn(AuthLoyaltyService.class, () -> true), null);
        Object commands = commands("m1");
        commands.getClass().getMethod("setage", int.class, int.class).invoke(commands, userId, age);
        module5.unregister();
    }

    /** Moves Module 1's clock through the real m1:clock command. */
    private void setClock(long hoursAhead) throws Exception {
        Object commands = commands("m1");
        commands.getClass().getMethod("clock", long.class).invoke(commands, hoursAhead);
        assertEquals(hoursAhead, ctx.getServiceReference(MovieDiscoveryService.class).getProperty("clockOffsetHours"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> movies(Map<String, Object> searchResult) {
        return (List<Map<String, Object>>) searchResult.get("movies");
    }

    private static List<Object> values(List<Map<String, Object>> rows, String key) {
        return rows.stream().map(row -> row.get(key)).toList();
    }

    private void sql(String statement, Object arg) throws Exception {
        sql("mem:osgi_module1", statement, arg);
    }

    /** Changes one of Module 1's private databases, using the H2 bundle's own driver class. */
    private void sql(String database, String statement, Object arg) throws Exception {
        Object h2 = bundle("com.h2database").loadClass("org.h2.jdbcx.JdbcDataSource").getConstructor().newInstance();
        h2.getClass().getMethod("setURL", String.class).invoke(h2, "jdbc:h2:" + database);
        h2.getClass().getMethod("setUser", String.class).invoke(h2, "sa");
        try (Connection conn = ((DataSource) h2).getConnection(); PreparedStatement ps = conn.prepareStatement(statement)) {
            ps.setObject(1, arg);
            assertEquals(1, ps.executeUpdate());
        }
    }

    private Bundle bundle(String nameEnding) {
        for (Bundle bundle : ctx.getBundles()) {
            if (bundle.getSymbolicName().endsWith(nameEnding)) {
                return bundle;
            }
        }
        throw new AssertionError("Missing bundle " + nameEnding);
    }

    private <T> T service(Class<T> type) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            ServiceReference<T> ref = ctx.getServiceReference(type);
            if (ref != null && ctx.getService(ref) != null) {
                return ctx.getService(ref);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Service not available: " + type.getSimpleName());
    }
}
