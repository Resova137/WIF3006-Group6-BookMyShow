package com.group6.bms.module1.internal;

import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import com.group6.bms.api.dto.BookingModels.ShowInfo;
import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import com.group6.bms.module1.internal.Movie.AgeRating;
import com.group6.bms.module1.internal.Movie.Genre;
import com.group6.bms.module1.internal.Movie.Language;
import com.group6.bms.module1.internal.Movie.ReleaseStatus;
import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Module 1 business rules (Abdul Hafiz, 22001157), the same as in Spring Boot.
 * The other modules are optional and dynamic, so this bundle keeps running while they are stopped.
 * Every error message starts with its error code, as in Module 4.
 */
@Component(
        service = MovieDiscoveryService.class,
        configurationPid = MovieDiscoveryServiceImpl.PID,
        configurationPolicy = ConfigurationPolicy.OPTIONAL,
        immediate = true
)
public class MovieDiscoveryServiceImpl implements MovieDiscoveryService {

    static final String PID = "com.group6.bms.module1.discovery";
    static final String CLOCK_OFFSET_HOURS = "clockOffsetHours";

    // M1.1 search
    private static final int GENRE_WEIGHT = 40;
    private static final int LANGUAGE_WEIGHT = 30;
    private static final int STATUS_WEIGHT = 20;
    private static final int RATING_WEIGHT = 10;
    private static final double MIN_MATCH_SCORE = 70;

    private final Module1Clock clock = new Module1Clock();
    private Module1Database database;
    private CustomerAges ages;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    private volatile NotificationAnalyticsService notifications;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    private volatile BookingLifecycleService bookings;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    private volatile AuthLoyaltyService auth;

    @Activate
    protected void activate(BundleContext context, Map<String, Object> config) {
        database = new Module1Database();
        ages = new CustomerAges(context);
        applyConfig(config);
        System.out.println("[OSGi Module 1] Activated MovieDiscoveryService.");
    }

    /** ConfigAdmin calls this when m1:clock changes the demo clock. */
    @Modified
    protected void applyConfig(Map<String, Object> config) {
        clock.setOffsetHours(config.get(CLOCK_OFFSET_HOURS) instanceof Number hours ? hours.longValue() : 0);
    }

    @Deactivate
    protected void deactivate() {
        ages.close();
        System.out.println("[OSGi Module 1] Deactivated MovieDiscoveryService (bundle stopped).");
    }

    // ---------------------------------------------------------------- M1.1 Search and rank movies

    /** One search filter: its name, how important it is and how to test a movie against it. */
    private record Filter(String name, int weight, Predicate<Movie> test) {
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> searchMovies(String genre, String language, Double minRating, String releaseStatus) {
        return (List<Map<String, Object>>) searchAndRank(genre, language, minRating, releaseStatus).get("movies");
    }

    @Override
    public Map<String, Object> searchAndRank(String genre, String language, Double minRating, String releaseStatus) {
        // Most important filter first, so the last one is always the next to relax.
        List<Filter> filters = new ArrayList<>();
        Genre wantedGenre = parse(Genre.class, "genre", genre);
        if (wantedGenre != null) {
            filters.add(new Filter("genre", GENRE_WEIGHT, m -> m.genre() == wantedGenre));
        }
        Language wantedLanguage = parse(Language.class, "language", language);
        if (wantedLanguage != null) {
            filters.add(new Filter("language", LANGUAGE_WEIGHT, m -> m.language() == wantedLanguage));
        }
        ReleaseStatus wantedStatus = parse(ReleaseStatus.class, "releaseStatus", releaseStatus);
        if (wantedStatus != null) {
            filters.add(new Filter("releaseStatus", STATUS_WEIGHT, m -> status(m) == wantedStatus));
        }
        if (minRating != null) {
            if (!(minRating >= 0 && minRating <= 10)) {
                throw new IllegalArgumentException("INVALID_FILTER: minRating must be between 0 and 10.");
            }
            filters.add(new Filter("minRating", RATING_WEIGHT, m -> m.rating() >= minRating));
        }

        List<Movie> movies = database.findMovies();
        List<String> relaxed = new ArrayList<>();
        List<Map<String, Object>> results;
        if (filters.isEmpty()) {
            results = movies.stream()
                    .filter(m -> status(m) != ReleaseStatus.ENDED)
                    .sorted(Comparator.comparingDouble(Movie::rating).reversed())
                    .map(this::describe)
                    .toList();
        } else {
            results = rank(movies, filters);
            while (results.isEmpty() && filters.size() > 1) {
                relaxed.add(filters.remove(filters.size() - 1).name());
                results = rank(movies, filters);
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("result", results.isEmpty() ? "NO_MATCH" : "OK");
        response.put("relaxedFilters", relaxed);
        response.put("movies", results);
        return response;
    }

    private List<Map<String, Object>> rank(List<Movie> movies, List<Filter> filters) {
        int totalWeight = filters.stream().mapToInt(Filter::weight).sum();
        List<Map<String, Object>> results = new ArrayList<>();
        for (Movie movie : movies) {
            List<String> missed = filters.stream().filter(f -> !f.test().test(movie)).map(Filter::name).toList();
            int matchedWeight = filters.stream().filter(f -> f.test().test(movie)).mapToInt(Filter::weight).sum();
            double score = 100.0 * matchedWeight / totalWeight;
            if (score >= MIN_MATCH_SCORE) {
                Map<String, Object> row = describe(movie);
                row.put("matchScore", round(score, 1));
                row.put("missedFilters", missed);
                results.add(row);
            }
        }
        results.sort(byHighest("matchScore").thenComparing(byHighest("rating")));
        return results;
    }

    // ---------------------------------------------------------------- M1.2 Submit verified review

    @Override
    public Map<String, Object> submitVerifiedReview(int userId, int movieId, int rating, String comment) {
        findCustomer(userId);
        Movie movie = findMovie(movieId);
        if (rating < 1 || rating > 10) {
            throw new IllegalArgumentException("INVALID_SCORE: Score must be a whole number from 1 to 10.");
        }
        if (comment != null && comment.length() > 500) {
            throw new IllegalArgumentException("INVALID_REQUEST: comment must be 500 characters or fewer.");
        }
        if (database.hasReview(userId, movieId)) {
            throw duplicateReview();
        }

        BookingLifecycleService m4 = bookings;
        if (m4 == null) {
            throw new IllegalStateException("BOOKING_SERVICE_UNAVAILABLE: Bookings cannot be checked right now. Please try again later.");
        }
        List<BookedShow> booked = bookedShows(m4, userId).stream().filter(b -> b.movie().id() == movieId).toList();
        if (booked.isEmpty()) {
            throw new IllegalArgumentException("NOT_VERIFIED_VIEWER: Only customers with a confirmed booking for this movie can review it.");
        }
        LocalDateTime opensAt = booked.stream().map(BookedShow::endTime).min(Comparator.naturalOrder()).orElseThrow();
        if (!opensAt.isBefore(clock.now())) {
            throw new IllegalArgumentException("SHOW_NOT_ENDED: You can review this movie after your show ends at " + opensAt + ".");
        }

        if (!database.addReview(userId, movieId, rating, comment, clock.now())) {
            throw duplicateReview(); // the same review was sent twice at the same moment
        }
        Movie updated = findMovie(movieId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("movieName", movie.name());
        response.put("score", rating);
        response.put("oldRating", round(movie.rating(), 2));
        response.put("newRating", round(updated.rating(), 2));
        response.put("reviewCount", updated.reviewCount());
        return response;
    }

    private static IllegalStateException duplicateReview() {
        return new IllegalStateException("DUPLICATE_REVIEW: You have already reviewed this movie.");
    }

    /** A movie the customer has a confirmed booking for, and when that show ends. */
    private record BookedShow(Movie movie, LocalDateTime endTime) {
    }

    /**
     * Bookings have no show time, so they are joined to shows by showId.
     * Shows have no movie ID, so they are matched to Module 1's movies by name.
     */
    private List<BookedShow> bookedShows(BookingLifecycleService m4, int userId) {
        List<Movie> movies = database.findMovies();
        List<ShowInfo> shows = m4.listShows();
        List<BookedShow> results = new ArrayList<>();
        for (CheckoutReceipt booking : m4.listBookings()) {
            if (booking.userId() != userId || !"CONFIRMED".equals(booking.status())) {
                continue;
            }
            for (ShowInfo show : shows) {
                for (Movie movie : movies) {
                    if (show.showId() == booking.showId() && movie.name().equalsIgnoreCase(show.movieName().trim())) {
                        results.add(new BookedShow(movie, show.showDateTime().plusMinutes(movie.durationMinutes())));
                    }
                }
            }
        }
        return results;
    }

    // ---------------------------------------------------------------- M1.3 Recommend movies

    @Override
    public List<Map<String, Object>> recommendMovies(int userId, int limit) {
        Customer customer = findCustomer(userId);
        if (limit < 1) {
            throw new IllegalArgumentException("INVALID_LIMIT: limit must be at least 1.");
        }

        // Without Module 4, or if it fails, there is no watch history, so everyone gets the top-rated list.
        BookingLifecycleService m4 = bookings;
        Map<Integer, Movie> watched = new LinkedHashMap<>();
        boolean historyAvailable = false;
        if (m4 != null) {
            try {
                bookedShows(m4, userId).stream()
                        .filter(b -> b.endTime().isBefore(clock.now()))
                        .forEach(b -> watched.put(b.movie().id(), b.movie()));
                historyAvailable = true;
            } catch (RuntimeException ex) {
                System.out.println("[OSGi Module 1] Module 4 could not list bookings; using top rated movies: " + ex.getMessage());
            }
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Movie candidate : database.findMovies()) {
            AgeCheck age = checkAge(customer.age(), candidate.ageRating());
            if (watched.containsKey(candidate.id())
                    || status(candidate) == ReleaseStatus.ENDED
                    || age.decision() == AgeDecision.BLOCKED) {
                continue;
            }
            Map<String, Object> row = describe(candidate);
            if (watched.isEmpty()) {
                row.put("score", round(candidate.rating() * 10, 1));
                row.put("reason", historyAvailable ? "Top rated" : "Top rated (watch history unavailable)");
            } else {
                long sameGenre = watched.values().stream().filter(m -> m.genre() == candidate.genre()).count();
                long sameLanguage = watched.values().stream().filter(m -> m.language() == candidate.language()).count();
                double score = 50.0 * sameGenre / watched.size()
                        + 20.0 * sameLanguage / watched.size()
                        + 3 * candidate.rating();
                row.put("score", round(score, 1));
                row.put("reason", recommendationReason(candidate, sameGenre, sameLanguage));
            }
            row.put("guardianRequired", age.decision() == AgeDecision.GUARDIAN_REQUIRED);
            results.add(row);
        }
        results.sort(byHighest("score"));
        return results.stream().limit(limit).toList();
    }

    private static String recommendationReason(Movie movie, long sameGenre, long sameLanguage) {
        if (sameGenre > 0) {
            return "You watched " + sameGenre + " " + movie.genre() + " movie(s)";
        }
        if (sameLanguage > 0) {
            return "You watched " + sameLanguage + " " + movie.language() + " movie(s)";
        }
        return "Highly rated";
    }

    // ---------------------------------------------------------------- M1.4 Send now-showing alerts

    /** An alert Module 3 could not deliver stays STORED and is tried again on the next run. Synchronized so none is sent twice. */
    @Override
    public synchronized Map<String, Object> sendNowShowingAlerts(Integer staffUserId) {
        requireStaff(staffUserId);
        int sent = 0;
        int stored = 0;
        int skipped = 0;
        for (Module1Database.WatchlistEntry entry : database.findWatchlistWithAlertOn()) {
            Customer customer = findCustomer(entry.userId());
            Movie movie = findMovie(entry.movieId());
            if (status(movie) != ReleaseStatus.NOW_SHOWING) {
                continue;
            }
            String message = movie.name() + " is now showing.";
            if (checkAge(customer.age(), movie.ageRating()).decision() == AgeDecision.BLOCKED
                    || database.isAlertSent(customer.id(), movie.id())) {
                skipped++;
                continue;
            }
            database.addAlert(customer.id(), movie.id(), message, clock.now()); // does nothing if it is already stored
            if (deliver(customer.id(), message)) {
                database.markAlertSent(customer.id(), movie.id());
                sent++;
            } else {
                stored++;
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sent", sent);
        response.put("stored", stored);
        response.put("skipped", skipped);
        return response;
    }

    private boolean deliver(int userId, String message) {
        NotificationAnalyticsService m3 = notifications;
        if (m3 == null) {
            System.out.println("[OSGi Module 1] Module 3 unavailable; alert kept as STORED: " + message);
            return false;
        }
        try {
            m3.dispatchSimulatedNotification(userId, "IN_APP", "NOW_SHOWING", message);
            return true;
        } catch (RuntimeException ex) {
            System.out.println("[OSGi Module 1] Module 3 could not deliver an alert, kept as STORED: " + ex.getMessage());
            return false;
        }
    }

    /** Skips the check until Module 5 exists, then enforces it. */
    private void requireStaff(Integer userId) {
        AuthLoyaltyService m5 = auth;
        if (m5 == null) {
            System.out.println("[OSGi Module 1] Module 5 unavailable; staff role not checked.");
            return;
        }
        if (userId == null) {
            throw new IllegalArgumentException("STAFF_ID_REQUIRED: staffUserId is required.");
        }
        if (!m5.hasRole(userId, "CINEMA_STAFF") && !m5.hasRole(userId, "ADMIN")) {
            throw new IllegalStateException("ACCESS_DENIED: User " + userId + " is not cinema staff or an administrator.");
        }
    }

    // ---------------------------------------------------------------- Watchlist (supporting CRUD for M1.4)

    @Override
    public Map<String, Object> manageWatchlist(int userId, int movieId, boolean add) {
        findCustomer(userId);
        Movie movie = findMovie(movieId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("movieId", movieId);
        response.put("movieName", movie.name());
        if (add) {
            // A movie that is already showing has nothing to wait for, so its alert stays off.
            boolean alertOn = status(movie) == ReleaseStatus.COMING_SOON;
            if (!database.addToWatchlist(userId, movieId, alertOn, clock.now())) {
                throw new IllegalStateException("ALREADY_IN_WATCHLIST: This movie is already in the watchlist.");
            }
            response.put("action", "ADDED");
            response.put("alertOn", alertOn);
        } else {
            if (!database.removeFromWatchlist(userId, movieId)) {
                throw new IllegalArgumentException("NOT_IN_WATCHLIST: This movie is not in the watchlist.");
            }
            response.put("action", "REMOVED");
        }
        return response;
    }

    // ---------------------------------------------------------------- M1.5 Validate age eligibility

    /** GUARDIAN_REQUIRED still counts as eligible, so Module 4 lets the booking continue. */
    private enum AgeDecision { ALLOWED, GUARDIAN_REQUIRED, BLOCKED }

    private record AgeCheck(AgeDecision decision, String reasonCode, String reason) {
    }

    /** Module 4 calls this before holding seats. It reads "eligible" and shows "reason" to the customer. */
    @Override
    public Map<String, Object> checkAgeEligibility(int userId, int movieId) {
        Customer customer = findCustomer(userId);
        Movie movie = findMovie(movieId);
        AgeCheck check = checkAge(customer.age(), movie.ageRating());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("eligible", check.decision() != AgeDecision.BLOCKED);
        response.put("decision", check.decision().name());
        response.put("reasonCode", check.reasonCode());
        response.put("reason", check.reason());
        response.put("ageRating", label(movie.ageRating()));
        return response;
    }

    private static AgeCheck checkAge(Integer age, AgeRating movieRating) {
        boolean ageKnown = age != null && age >= 0 && age <= 120;
        // An unrated movie is treated as 18, the safest choice.
        AgeRating rating = movieRating != null ? movieRating : AgeRating.AGE_18;

        if (rating == AgeRating.U || (ageKnown && age >= rating.minimumAge)) {
            return movieRating == null
                    ? new AgeCheck(AgeDecision.ALLOWED, "MOVIE_NOT_RATED", "Movie has no age rating, so it is treated as 18. Customer is old enough.")
                    : new AgeCheck(AgeDecision.ALLOWED, "AGE_OK", "Customer meets the " + rating.label + " age rating.");
        }

        AgeDecision decision = rating == AgeRating.P12 ? AgeDecision.GUARDIAN_REQUIRED : AgeDecision.BLOCKED;
        if (movieRating == null) {
            return new AgeCheck(decision, "MOVIE_NOT_RATED", "Movie has no age rating, so it is treated as 18.");
        }
        if (!ageKnown) {
            return new AgeCheck(decision, "AGE_UNKNOWN",
                    "Movie is rated " + rating.label + " and the customer's age is unknown. Please update the profile.");
        }
        if (decision == AgeDecision.GUARDIAN_REQUIRED) {
            return new AgeCheck(decision, "UNDER_12", "Customers under 12 need a guardian for a P12 movie.");
        }
        return new AgeCheck(decision, "UNDER_MINIMUM_AGE",
                "Movie is rated " + rating.label + "; customer age is " + age + ".");
    }

    /**
     * Supporting: saves a customer's age. Not in the shared API, so only this bundle's m1:setage command uses it.
     * The account must exist, because a saved age would otherwise go to whoever registers with that ID later.
     */
    void setCustomerAge(int userId, int age) {
        AuthLoyaltyService m5 = auth;
        if (m5 == null) {
            throw new IllegalStateException("ACCOUNT_SERVICE_UNAVAILABLE: Accounts cannot be checked right now. Please try again later.");
        }
        if (!m5.hasRole(userId, "CUSTOMER")) { // staff and administrators count as customers too
            throw new IllegalArgumentException("USER_NOT_FOUND: User " + userId + " has no active account. Register with m5:register first.");
        }
        if (age < 0 || age > 120) {
            throw new IllegalArgumentException("INVALID_AGE: age must be between 0 and 120.");
        }
        ages.save(userId, age);
    }

    // ---------------------------------------------------------------- Shared helpers

    /** The age is null when the customer has not given one. */
    private record Customer(int id, Integer age) {
    }

    /**
     * Accounts belong to Module 5, so a customer Module 1 has no age for is a customer of unknown age.
     * Rejecting them would stop every newly registered customer from booking through Module 4.
     */
    private Customer findCustomer(int userId) {
        if (userId < 1) {
            throw new IllegalArgumentException("USER_NOT_FOUND: User " + userId + " does not exist.");
        }
        return new Customer(userId, ages.find(userId));
    }

    private Movie findMovie(int movieId) {
        Movie movie = database.findMovie(movieId);
        if (movie == null) {
            throw new IllegalArgumentException("MOVIE_NOT_FOUND: Movie " + movieId + " does not exist.");
        }
        return movie;
    }

    private static String label(AgeRating rating) {
        return rating != null ? rating.label : "NOT_RATED";
    }

    private ReleaseStatus status(Movie movie) {
        return movie.statusAt(clock.now());
    }

    /** Only plain Java types go in the map, because other bundles cannot see this bundle's enums. */
    private Map<String, Object> describe(Movie movie) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("movieId", movie.id());
        row.put("movieName", movie.name());
        row.put("genre", movie.genre().name());
        row.put("language", movie.language().name());
        row.put("rating", round(movie.rating(), 2));
        row.put("ageRating", label(movie.ageRating()));
        row.put("releaseStatus", status(movie).name());
        return row;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String filterName, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("INVALID_FILTER: Unknown " + filterName + " '" + value + "'. Use one of "
                    + Arrays.toString(type.getEnumConstants()) + ".");
        }
    }

    private static Comparator<Map<String, Object>> byHighest(String key) {
        return Comparator.comparingDouble((Map<String, Object> row) -> (double) row.get(key)).reversed();
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }
}
