package com.group6.bms.api.module1;

import java.util.List;
import java.util.Map;

/**
 * Pure OSGi service interface slot for Module 1: Movie Discovery, Ratings and Watchlist.
 * Assigned Owner: Abdul Hafiz Bin Abdul Rahim (22001157).
 */
public interface MovieDiscoveryService {
    List<Map<String, Object>> searchMovies(String genre, String language, Double minRating, String releaseStatus);
    Map<String, Object> submitVerifiedReview(int userId, int movieId, int rating, String comment);
    List<Map<String, Object>> recommendMovies(int userId, int limit);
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
