package com.example.bookmyshow.module1.api;

import java.util.List;
import java.util.Map;

/**
 * Pure Java service contract slot for Module 1: Movie Discovery, Ratings and Watchlist.
 * Assigned Owner: Abdul Hafiz Bin Abdul Rahim (22001157).
 * Teammate implements this interface with a Spring @Service on branch feature/module-1.
 */
public interface MovieDiscoveryService {

    /** M1.1 Multi-criteria movie search and filtering (genre, language, rating, release status). */
    List<Map<String, Object>> searchMovies(String genre, String language, Double minRating, String releaseStatus);

    /** M1.2 Verified-viewer reviews and weighted rating recalculation. */
    Map<String, Object> submitVerifiedReview(int userId, int movieId, int rating, String comment);

    /** M1.3 Content-based movie recommendation engine (genre, language, watch history). */
    List<Map<String, Object>> recommendMovies(int userId, int limit);

    /** M1.4 Personal watchlist management with release alert triggers. */
    Map<String, Object> manageWatchlist(int userId, int movieId, boolean add);

    /**
     * M1.5 Age-rating (U, P12, 16, 18) eligibility validation.
     * Returns a structured map containing {@code "eligible"} (boolean) and {@code "reason"} (String).
     */
    Map<String, Object> checkAgeEligibility(int userId, int movieId);

    /**
     * Legacy boolean age-rating eligibility check retained for backwards compatibility.
     * Delegates to {@link #checkAgeEligibility(int, int)}.
     */
    default boolean isAgeEligible(int userId, int movieId) {
        Map<String, Object> result = checkAgeEligibility(userId, movieId);
        if (result == null) {
            return false;
        }
        Object eligible = result.get("eligible");
        if (eligible instanceof Boolean b) {
            return b;
        }
        return eligible instanceof String s && Boolean.parseBoolean(s.trim());
    }

    /**
     * M1.1 Same search as {@link #searchMovies}, but also says which filters were relaxed.
     * Returns {@code result} (OK or NO_MATCH), {@code relaxedFilters} and {@code movies}.
     */
    default Map<String, Object> searchAndRank(String genre, String language, Double minRating, String releaseStatus) {
        throw new UnsupportedOperationException("searchAndRank is not implemented.");
    }

    /**
     * M1.4 Alerts customers whose saved movies have started showing, once per movie.
     * Returns how many alerts were {@code sent}, {@code stored} and {@code skipped}.
     */
    default Map<String, Object> sendNowShowingAlerts(Integer staffUserId) {
        throw new UnsupportedOperationException("sendNowShowingAlerts is not implemented.");
    }
}
