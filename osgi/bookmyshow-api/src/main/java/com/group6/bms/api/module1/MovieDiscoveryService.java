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
    boolean isAgeEligible(int userId, int movieId);
}
