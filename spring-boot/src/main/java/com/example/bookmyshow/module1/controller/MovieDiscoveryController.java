package com.example.bookmyshow.module1.controller;

import com.example.bookmyshow.module1.dto.ReviewRequest;
import com.example.bookmyshow.module1.model.NowShowingAlert;
import com.example.bookmyshow.module1.model.Review;
import com.example.bookmyshow.module1.service.Module1Clock;
import com.example.bookmyshow.module1.service.MovieDiscoveryServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/module1")
@Tag(name = "Module 1: Movie Discovery, Ratings & Watchlist",
        description = "Abdul Hafiz Bin Abdul Rahim (22001157) — M1.1 Search and Rank, M1.2 Verified Review, "
                + "M1.3 Recommendations, M1.4 Now-Showing Alerts, M1.5 Age Eligibility")
public class MovieDiscoveryController {

    private final MovieDiscoveryServiceImpl service;
    private final Module1Clock clock;

    public MovieDiscoveryController(MovieDiscoveryServiceImpl service, Module1Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/movies/search")
    @Operation(summary = "M1.1 Rank movies by how well they match the filters; relaxes the least important filter if none match")
    public Map<String, Object> search(
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) Double minRating,
            @RequestParam(required = false) String releaseStatus) {
        return service.searchAndRank(genre, language, minRating, releaseStatus);
    }

    @PostMapping("/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "M1.2 Submit a review (1-10); needs a confirmed booking for a show that has ended")
    public Map<String, Object> submitReview(@Valid @RequestBody ReviewRequest request) {
        return service.submitVerifiedReview(request.userId(), request.movieId(), request.score(), request.comment());
    }

    @GetMapping("/movies/{movieId}/reviews")
    @Operation(summary = "M1.2 List a movie's reviews, newest first")
    public List<Review> getReviews(@PathVariable int movieId) {
        return service.getReviews(movieId);
    }

    @GetMapping("/users/{userId}/recommendations")
    @Operation(summary = "M1.3 Recommend unwatched movies with a score and reason for each")
    public List<Map<String, Object>> recommend(@PathVariable int userId, @RequestParam(defaultValue = "5") int limit) {
        return service.recommendMovies(userId, limit);
    }

    @PostMapping("/alerts/now-showing")
    @Operation(summary = "M1.4 Staff: alert customers whose saved movies have started showing, once per movie")
    public Map<String, Object> sendAlerts(@RequestParam(required = false) Integer staffUserId) {
        return service.sendNowShowingAlerts(staffUserId);
    }

    @GetMapping("/users/{userId}/alerts")
    @Operation(summary = "M1.4 List a customer's alerts, newest first")
    public List<NowShowingAlert> getAlerts(@PathVariable int userId) {
        return service.getAlerts(userId);
    }

    @GetMapping("/users/{userId}/movies/{movieId}/age-check")
    @Operation(summary = "M1.5 Check a customer's age against the movie's age rating (also used by M4.1)")
    public Map<String, Object> checkAge(@PathVariable int userId, @PathVariable int movieId) {
        return service.checkAgeEligibility(userId, movieId);
    }

    @GetMapping("/users/{userId}/watchlist")
    @Operation(summary = "Supporting: view a customer's watchlist")
    public List<Map<String, Object>> getWatchlist(@PathVariable int userId) {
        return service.getWatchlist(userId);
    }

    @PostMapping("/users/{userId}/watchlist/{movieId}")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Supporting: save a movie to the watchlist")
    public Map<String, Object> addToWatchlist(@PathVariable int userId, @PathVariable int movieId) {
        return service.manageWatchlist(userId, movieId, true);
    }

    @DeleteMapping("/users/{userId}/watchlist/{movieId}")
    @Operation(summary = "Supporting: remove a movie from the watchlist")
    public Map<String, Object> removeFromWatchlist(@PathVariable int userId, @PathVariable int movieId) {
        return service.manageWatchlist(userId, movieId, false);
    }

    @PostMapping("/demo/clock")
    @Operation(summary = "Demo only: set how many hours Module 1's clock runs ahead of real time (0 = real time)")
    public Map<String, Object> setDemoClock(@RequestParam int hoursAhead) {
        clock.setOffsetHours(hoursAhead);
        return Map.of("hoursAhead", hoursAhead, "module1Time", clock.now().toString());
    }
}
