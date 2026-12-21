package com.group6.bms.module1.internal;

import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.module1.internal.Module1Database.Customer;
import com.group6.bms.module1.internal.Movie.AgeRating;
import org.osgi.service.component.annotations.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Module 1 business rules (Abdul Hafiz, 22001157), the same as in Spring Boot.
 * Every error message starts with its error code, as in Module 4.
 */
@Component(
        service = MovieDiscoveryService.class,
        configurationPid = "com.group6.bms.module1.discovery",
        configurationPolicy = ConfigurationPolicy.OPTIONAL,
        immediate = true
)
public class MovieDiscoveryServiceImpl implements MovieDiscoveryService {

    private final Module1Clock clock = new Module1Clock();
    private Module1Database database;

    @Activate
    protected void activate(Map<String, Object> config) {
        database = new Module1Database();
        applyConfig(config);
        System.out.println("[OSGi Module 1] Activated MovieDiscoveryService.");
    }

    /** ConfigAdmin calls this when bms:clock changes the demo clock. */
    @Modified
    protected void applyConfig(Map<String, Object> config) {
        clock.setOffsetHours(config.get("clockOffsetHours") instanceof Number hours ? hours.longValue() : 0);
    }

    @Deactivate
    protected void deactivate() {
        System.out.println("[OSGi Module 1] Deactivated MovieDiscoveryService (bundle stopped).");
    }

    // ---------------------------------------------------------------- M1.1 Search and rank movies

    @Override
    public List<Map<String, Object>> searchMovies(String genre, String language, Double minRating, String releaseStatus) {
        throw new UnsupportedOperationException("M1.1 is not implemented yet.");
    }

    // ---------------------------------------------------------------- M1.2 Submit verified review

    @Override
    public Map<String, Object> submitVerifiedReview(int userId, int movieId, int rating, String comment) {
        throw new UnsupportedOperationException("M1.2 is not implemented yet.");
    }

    // ---------------------------------------------------------------- M1.3 Recommend movies

    @Override
    public List<Map<String, Object>> recommendMovies(int userId, int limit) {
        throw new UnsupportedOperationException("M1.3 is not implemented yet.");
    }

    // ---------------------------------------------------------------- M1.4 Send now-showing alerts

    @Override
    public Map<String, Object> manageWatchlist(int userId, int movieId, boolean add) {
        throw new UnsupportedOperationException("M1.4 is not implemented yet.");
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

    // ---------------------------------------------------------------- Shared helpers

    private Customer findCustomer(int userId) {
        Customer customer = database.findCustomer(userId);
        if (customer == null) {
            throw new IllegalArgumentException("USER_NOT_FOUND: User " + userId + " does not exist.");
        }
        return customer;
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
}
