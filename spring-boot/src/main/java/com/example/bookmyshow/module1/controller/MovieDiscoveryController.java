package com.example.bookmyshow.module1.controller;

import com.example.bookmyshow.module1.service.Module1Clock;
import com.example.bookmyshow.module1.service.MovieDiscoveryServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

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

    @GetMapping("/users/{userId}/movies/{movieId}/age-check")
    @Operation(summary = "M1.5 Check a customer's age against the movie's age rating (also used by M4.1)")
    public Map<String, Object> checkAge(@PathVariable int userId, @PathVariable int movieId) {
        return service.checkAgeEligibility(userId, movieId);
    }
}
