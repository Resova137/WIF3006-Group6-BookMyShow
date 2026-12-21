package com.example.bookmyshow.module1.service;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.api.MovieDiscoveryService;
import com.example.bookmyshow.module1.enums.AgeDecision;
import com.example.bookmyshow.module1.enums.AgeRating;
import com.example.bookmyshow.module1.enums.ReleaseStatus;
import com.example.bookmyshow.module1.exception.MovieDiscoveryException;
import com.example.bookmyshow.module1.model.MovieProfile;
import com.example.bookmyshow.module1.repository.MovieProfileRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Module 1 business rules. Modules 3 and 5 are looked up only when needed (ObjectProvider),
 * so Module 1 still works while they are missing.
 */
@Service
public class MovieDiscoveryServiceImpl implements MovieDiscoveryService {

    // M1.1 search
    private static final int GENRE_WEIGHT = 40;
    private static final int LANGUAGE_WEIGHT = 30;
    private static final int STATUS_WEIGHT = 20;
    private static final int RATING_WEIGHT = 10;
    private static final double MIN_MATCH_SCORE = 70;

    // M1.2 weighted rating: the starting rating counts as this many votes
    private static final double DEFAULT_STARTING_RATING = 6.0;

    private final MovieRepository movieRepository;
    private final UserRepository userRepository;
    private final MovieProfileRepository profileRepository;
    private final Module1Clock clock;

    public MovieDiscoveryServiceImpl(
            MovieRepository movieRepository,
            UserRepository userRepository,
            MovieProfileRepository profileRepository,
            Module1Clock clock) {
        this.movieRepository = movieRepository;
        this.userRepository = userRepository;
        this.profileRepository = profileRepository;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- M1.1 Search and rank movies

    /** One search filter: its name, how important it is and how to test a movie against it. */
    private record Filter(String name, int weight, Predicate<MovieView> test) {
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> searchMovies(String genre, String language, Double minRating, String releaseStatus) {
        return (List<Map<String, Object>>) searchAndRank(genre, language, minRating, releaseStatus).get("movies");
    }

    /** Same search as {@link #searchMovies}, but also says which filters were relaxed. */
    public Map<String, Object> searchAndRank(String genre, String language, Double minRating, String releaseStatus) {
        // Most important filter first, so the last one is always the next to relax.
        List<Filter> filters = new ArrayList<>();
        Genre wantedGenre = parse(Genre.class, "genre", genre);
        if (wantedGenre != null) {
            filters.add(new Filter("genre", GENRE_WEIGHT, m -> m.movie().getGenre() == wantedGenre));
        }
        Language wantedLanguage = parse(Language.class, "language", language);
        if (wantedLanguage != null) {
            filters.add(new Filter("language", LANGUAGE_WEIGHT, m -> m.movie().getLanguage() == wantedLanguage));
        }
        ReleaseStatus wantedStatus = parse(ReleaseStatus.class, "releaseStatus", releaseStatus);
        if (wantedStatus != null) {
            filters.add(new Filter("releaseStatus", STATUS_WEIGHT, m -> m.status() == wantedStatus));
        }
        if (minRating != null) {
            if (!(minRating >= 0 && minRating <= 10)) {
                throw badRequest("INVALID_FILTER", "minRating must be between 0 and 10.");
            }
            filters.add(new Filter("minRating", RATING_WEIGHT, m -> m.rating() >= minRating));
        }

        List<MovieView> movies = loadMovies();
        List<String> relaxed = new ArrayList<>();
        List<Map<String, Object>> results;
        if (filters.isEmpty()) {
            results = movies.stream()
                    .filter(m -> m.status() != ReleaseStatus.ENDED)
                    .sorted(Comparator.comparingDouble(MovieView::rating).reversed())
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

    private List<Map<String, Object>> rank(List<MovieView> movies, List<Filter> filters) {
        int totalWeight = filters.stream().mapToInt(Filter::weight).sum();
        List<Map<String, Object>> results = new ArrayList<>();
        for (MovieView movie : movies) {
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
        throw new UnsupportedOperationException("M1.2 is not implemented yet.");
    }

    private double weightedRating(Movie movie) {
        return movie.getRating() > 0 ? movie.getRating() : DEFAULT_STARTING_RATING;
    }

    // ---------------------------------------------------------------- M1.3 Recommend movies

    @Override
    public List<Map<String, Object>> recommendMovies(int userId, int limit) {
        throw new UnsupportedOperationException("M1.3 is not implemented yet.");
    }

    // ---------------------------------------------------------------- M1.4 Send now-showing alerts

    // ---------------------------------------------------------------- M1.5 Validate age eligibility

    private record AgeCheck(AgeDecision decision, String reasonCode, String reason) {
    }

    /** Module 4 calls this before holding seats. It reads "eligible" and shows "reason" to the customer. */
    @Override
    public Map<String, Object> checkAgeEligibility(int userId, int movieId) {
        User user = findUser(userId);
        MovieView movie = view(findMovie(movieId));
        AgeCheck check = checkAge(user.getAge(), movie.ageRating());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("eligible", check.decision() != AgeDecision.BLOCKED);
        response.put("decision", check.decision().name());
        response.put("reasonCode", check.reasonCode());
        response.put("reason", check.reason());
        response.put("ageRating", label(movie.ageRating()));
        return response;
    }

    private AgeCheck checkAge(Integer age, AgeRating movieRating) {
        boolean ageKnown = age != null && age >= 0 && age <= 120;
        // An unrated movie is treated as 18, the safest choice.
        AgeRating rating = movieRating != null ? movieRating : AgeRating.AGE_18;

        if (rating == AgeRating.U || (ageKnown && age >= rating.getMinimumAge())) {
            return movieRating == null
                    ? new AgeCheck(AgeDecision.ALLOWED, "MOVIE_NOT_RATED", "Movie has no age rating, so it is treated as 18. Customer is old enough.")
                    : new AgeCheck(AgeDecision.ALLOWED, "AGE_OK", "Customer meets the " + rating.getLabel() + " age rating.");
        }

        AgeDecision decision = rating == AgeRating.P12 ? AgeDecision.GUARDIAN_REQUIRED : AgeDecision.BLOCKED;
        if (movieRating == null) {
            return new AgeCheck(decision, "MOVIE_NOT_RATED", "Movie has no age rating, so it is treated as 18.");
        }
        if (!ageKnown) {
            return new AgeCheck(decision, "AGE_UNKNOWN",
                    "Movie is rated " + rating.getLabel() + " and the customer's age is unknown. Please update the profile.");
        }
        if (decision == AgeDecision.GUARDIAN_REQUIRED) {
            return new AgeCheck(decision, "UNDER_12", "Customers under 12 need a guardian for a P12 movie.");
        }
        return new AgeCheck(decision, "UNDER_MINIMUM_AGE",
                "Movie is rated " + rating.getLabel() + "; customer age is " + age + ".");
    }

    @Override
    public Map<String, Object> manageWatchlist(int userId, int movieId, boolean add) {
        throw new UnsupportedOperationException("M1.4 is not implemented yet.");
    }

    // ---------------------------------------------------------------- Shared helpers

    /** A movie together with the values Module 1 works out for it. */
    private record MovieView(Movie movie, AgeRating ageRating, ReleaseStatus status, double rating) {
    }

    private List<MovieView> loadMovies() {
        return movieRepository.findAll().stream().map(this::view).toList();
    }

    private MovieView view(Movie movie) {
        // Movies added by other modules have no profile: no age rating and no end date.
        MovieProfile profile = profileRepository.findById(movie.getId()).orElseGet(MovieProfile::new);
        LocalDateTime now = clock.now();
        ReleaseStatus status = ReleaseStatus.NOW_SHOWING;
        if (movie.getReleaseDate() != null && now.isBefore(toLocalDateTime(movie.getReleaseDate()))) {
            status = ReleaseStatus.COMING_SOON;
        } else if (profile.getShowingUntil() != null && now.isAfter(profile.getShowingUntil())) {
            status = ReleaseStatus.ENDED;
        }
        return new MovieView(movie, profile.getAgeRating(), status, weightedRating(movie));
    }

    private Map<String, Object> describe(MovieView view) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("movieId", view.movie().getId());
        row.put("movieName", view.movie().getMovieName());
        row.put("genre", view.movie().getGenre());
        row.put("language", view.movie().getLanguage());
        row.put("rating", round(view.rating(), 2));
        row.put("ageRating", label(view.ageRating()));
        row.put("releaseStatus", view.status().name());
        return row;
    }

    private LocalDateTime toLocalDateTime(Date date) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(date.getTime()), clock.zone());
    }

    private User findUser(int userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> notFound("USER_NOT_FOUND", "User " + userId + " does not exist."));
    }

    private Movie findMovie(int movieId) {
        return movieRepository.findById(movieId)
                .orElseThrow(() -> notFound("MOVIE_NOT_FOUND", "Movie " + movieId + " does not exist."));
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String filterName, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw badRequest("INVALID_FILTER", "Unknown " + filterName + " '" + value + "'. Use one of "
                    + Arrays.toString(type.getEnumConstants()) + ".");
        }
    }

    private static Comparator<Map<String, Object>> byHighest(String key) {
        return Comparator.comparingDouble((Map<String, Object> row) -> (double) row.get(key)).reversed();
    }

    private static String label(AgeRating rating) {
        return rating != null ? rating.getLabel() : "NOT_RATED";
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }

    private static MovieDiscoveryException badRequest(String errorCode, String message) {
        return new MovieDiscoveryException(HttpStatus.BAD_REQUEST, errorCode, message);
    }

    private static MovieDiscoveryException notFound(String errorCode, String message) {
        return new MovieDiscoveryException(HttpStatus.NOT_FOUND, errorCode, message);
    }
}
