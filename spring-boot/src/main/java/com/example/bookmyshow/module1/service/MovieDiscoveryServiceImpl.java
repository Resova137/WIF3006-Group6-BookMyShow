package com.example.bookmyshow.module1.service;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.api.MovieDiscoveryService;
import com.example.bookmyshow.module1.enums.AgeDecision;
import com.example.bookmyshow.module1.enums.AgeRating;
import com.example.bookmyshow.module1.enums.AlertStatus;
import com.example.bookmyshow.module1.enums.ReleaseStatus;
import com.example.bookmyshow.module1.exception.MovieDiscoveryException;
import com.example.bookmyshow.module1.model.MovieProfile;
import com.example.bookmyshow.module1.model.NowShowingAlert;
import com.example.bookmyshow.module1.model.Review;
import com.example.bookmyshow.module1.model.WatchlistEntry;
import com.example.bookmyshow.module1.repository.CustomerBookingRepository;
import com.example.bookmyshow.module1.repository.MovieProfileRepository;
import com.example.bookmyshow.module1.repository.NowShowingAlertRepository;
import com.example.bookmyshow.module1.repository.ReviewRepository;
import com.example.bookmyshow.module1.repository.WatchlistRepository;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Module 1 business rules. Modules 3 and 5 are looked up only when needed (ObjectProvider),
 * so Module 1 still works while they are missing.
 */
@Service
public class MovieDiscoveryServiceImpl implements MovieDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(MovieDiscoveryServiceImpl.class);

    // M1.1 search
    private static final int GENRE_WEIGHT = 40;
    private static final int LANGUAGE_WEIGHT = 30;
    private static final int STATUS_WEIGHT = 20;
    private static final int RATING_WEIGHT = 10;
    private static final double MIN_MATCH_SCORE = 70;

    // M1.2 weighted rating: the starting rating counts as this many votes
    private static final int STARTING_VOTES = 5;
    private static final double DEFAULT_STARTING_RATING = 6.0;

    private final MovieRepository movieRepository;
    private final UserRepository userRepository;
    private final ShowRepository showRepository;
    private final CustomerBookingRepository bookingRepository;
    private final MovieProfileRepository profileRepository;
    private final ReviewRepository reviewRepository;
    private final WatchlistRepository watchlistRepository;
    private final NowShowingAlertRepository alertRepository;
    private final ObjectProvider<NotificationAnalyticsService> notificationProvider;
    private final ObjectProvider<AuthLoyaltyService> authProvider;
    private final Module1Clock clock;

    public MovieDiscoveryServiceImpl(
            MovieRepository movieRepository,
            UserRepository userRepository,
            ShowRepository showRepository,
            CustomerBookingRepository bookingRepository,
            MovieProfileRepository profileRepository,
            ReviewRepository reviewRepository,
            WatchlistRepository watchlistRepository,
            NowShowingAlertRepository alertRepository,
            ObjectProvider<NotificationAnalyticsService> notificationProvider,
            ObjectProvider<AuthLoyaltyService> authProvider,
            Module1Clock clock) {
        this.movieRepository = movieRepository;
        this.userRepository = userRepository;
        this.showRepository = showRepository;
        this.bookingRepository = bookingRepository;
        this.profileRepository = profileRepository;
        this.reviewRepository = reviewRepository;
        this.watchlistRepository = watchlistRepository;
        this.alertRepository = alertRepository;
        this.notificationProvider = notificationProvider;
        this.authProvider = authProvider;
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
    @Override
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
        findUser(userId);
        Movie movie = findMovie(movieId);
        if (rating < 1 || rating > 10) {
            throw badRequest("INVALID_SCORE", "Score must be a whole number from 1 to 10.");
        }
        if (reviewRepository.existsByUserIdAndMovieId(userId, movieId)) {
            throw duplicateReview();
        }

        List<Show> bookedShows = bookedShows(userId).stream()
                .filter(show -> show.getMovie().getId() == movieId)
                .toList();
        if (bookedShows.isEmpty()) {
            throw badRequest("NOT_VERIFIED_VIEWER", "Only customers with a confirmed booking for this movie can review it.");
        }
        if (bookedShows.stream().noneMatch(this::hasEnded)) {
            LocalDateTime opensAt = bookedShows.stream().map(this::endTime).min(Comparator.naturalOrder()).orElseThrow();
            throw badRequest("SHOW_NOT_ENDED", "You can review this movie after your show ends at " + opensAt + ".");
        }

        double oldRating = weightedRating(movie);
        try {
            reviewRepository.saveAndFlush(Review.builder()
                    .userId(userId)
                    .movieId(movieId)
                    .score(rating)
                    .comment(comment)
                    .createdAt(clock.now())
                    .build());
        } catch (DataIntegrityViolationException ex) {
            throw duplicateReview(); // the same review was sent twice at the same moment
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("movieName", movie.getMovieName());
        response.put("score", rating);
        response.put("oldRating", round(oldRating, 2));
        response.put("newRating", round(weightedRating(movie), 2));
        response.put("reviewCount", getReviews(movieId).size());
        return response;
    }

    public List<Review> getReviews(int movieId) {
        findMovie(movieId);
        return reviewRepository.findByMovieIdOrderByCreatedAtDesc(movieId);
    }

    /** (5 x starting rating + sum of scores) / (5 + number of reviews), so one extreme score cannot swing it. */
    private double weightedRating(Movie movie) {
        double starting = movie.getRating() > 0 ? movie.getRating() : DEFAULT_STARTING_RATING;
        List<Review> reviews = reviewRepository.findByMovieIdOrderByCreatedAtDesc(movie.getId());
        int sum = reviews.stream().mapToInt(Review::getScore).sum();
        return (STARTING_VOTES * starting + sum) / (STARTING_VOTES + reviews.size());
    }

    // ---------------------------------------------------------------- M1.3 Recommend movies

    @Override
    public List<Map<String, Object>> recommendMovies(int userId, int limit) {
        User user = findUser(userId);
        if (limit < 1) {
            throw badRequest("INVALID_LIMIT", "limit must be at least 1.");
        }

        Map<Integer, Movie> watched = new LinkedHashMap<>();
        bookedShows(userId).stream()
                .filter(this::hasEnded)
                .forEach(show -> watched.put(show.getMovie().getId(), show.getMovie()));

        List<Map<String, Object>> results = new ArrayList<>();
        for (MovieView candidate : loadMovies()) {
            AgeCheck age = checkAge(user.getAge(), candidate.ageRating());
            if (watched.containsKey(candidate.movie().getId())
                    || candidate.status() == ReleaseStatus.ENDED
                    || age.decision() == AgeDecision.BLOCKED) {
                continue;
            }
            Map<String, Object> row = describe(candidate);
            if (watched.isEmpty()) {
                row.put("score", round(candidate.rating() * 10, 1));
                row.put("reason", "Top rated");
            } else {
                Genre genre = candidate.movie().getGenre();
                Language language = candidate.movie().getLanguage();
                long sameGenre = watched.values().stream().filter(m -> m.getGenre() == genre).count();
                long sameLanguage = watched.values().stream().filter(m -> m.getLanguage() == language).count();
                double score = 50.0 * sameGenre / watched.size()
                        + 20.0 * sameLanguage / watched.size()
                        + 3 * candidate.rating();
                row.put("score", round(score, 1));
                row.put("reason", recommendationReason(genre, sameGenre, language, sameLanguage));
            }
            row.put("guardianRequired", age.decision() == AgeDecision.GUARDIAN_REQUIRED);
            results.add(row);
        }
        results.sort(byHighest("score"));
        return results.stream().limit(limit).toList();
    }

    private String recommendationReason(Genre genre, long sameGenre, Language language, long sameLanguage) {
        if (sameGenre > 0) {
            return "You watched " + sameGenre + " " + genre + " movie(s)";
        }
        if (sameLanguage > 0) {
            return "You watched " + sameLanguage + " " + language + " movie(s)";
        }
        return "Highly rated";
    }

    // ---------------------------------------------------------------- M1.4 Send now-showing alerts

    /**
     * Not @Transactional on purpose: each alert is saved on its own,
     * so one failed delivery cannot undo the others.
     * An alert Module 3 could not deliver stays STORED and is tried again on the next run.
     * Synchronized so none is sent twice.
     */
    @Override
    public synchronized Map<String, Object> sendNowShowingAlerts(Integer staffUserId) {
        requireStaff(staffUserId);
        int sent = 0;
        int stored = 0;
        int skipped = 0;
        for (WatchlistEntry entry : watchlistRepository.findByAlertOnTrue()) {
            User user = userRepository.findById(entry.getUserId()).orElse(null);
            Movie movie = movieRepository.findById(entry.getMovieId()).orElse(null);
            if (user == null || movie == null) {
                continue;
            }
            MovieView view = view(movie);
            if (view.status() != ReleaseStatus.NOW_SHOWING) {
                continue;
            }
            NowShowingAlert alert = alertRepository.findByUserIdAndMovieId(user.getId(), movie.getId()).orElse(null);
            if ((alert != null && alert.getStatus() == AlertStatus.SENT)
                    || checkAge(user.getAge(), view.ageRating()).decision() == AgeDecision.BLOCKED) {
                skipped++;
                continue;
            }
            if (alert == null) {
                alert = alertRepository.save(NowShowingAlert.builder()
                        .userId(user.getId())
                        .movieId(movie.getId())
                        .message(movie.getMovieName() + " is now showing.")
                        .status(AlertStatus.STORED)
                        .createdAt(clock.now())
                        .build());
            }
            if (deliver(alert)) {
                alert.setStatus(AlertStatus.SENT);
                alertRepository.save(alert);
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

    public List<NowShowingAlert> getAlerts(int userId) {
        findUser(userId);
        return alertRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    private boolean deliver(NowShowingAlert alert) {
        NotificationAnalyticsService m3 = notificationProvider.getIfAvailable();
        if (m3 == null) {
            log.info("[Module 1] Module 3 unavailable; alert kept as STORED: {}", alert.getMessage());
            return false;
        }
        try {
            m3.dispatchSimulatedNotification(alert.getUserId(), "IN_APP", "NOW_SHOWING", alert.getMessage());
            return true;
        } catch (RuntimeException ex) {
            log.warn("[Module 1] Module 3 could not deliver an alert, kept as STORED: {}", ex.getMessage());
            return false;
        }
    }

    /** Same rule as Module 2: skip the check until Module 5 exists, then enforce it. */
    private void requireStaff(Integer userId) {
        AuthLoyaltyService m5 = authProvider.getIfAvailable();
        if (m5 == null) {
            log.info("[Module 1] Module 5 unavailable; staff role not checked (userId={}).", userId);
            return;
        }
        if (userId == null) {
            throw new MovieDiscoveryException(HttpStatus.FORBIDDEN, "STAFF_ID_REQUIRED", "staffUserId is required.");
        }
        if (!m5.hasRole(userId, "CINEMA_STAFF") && !m5.hasRole(userId, "ADMIN")) {
            throw new MovieDiscoveryException(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                    "User " + userId + " is not cinema staff or an administrator.");
        }
    }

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

    // ---------------------------------------------------------------- Watchlist (supporting CRUD for M1.4)

    @Override
    public Map<String, Object> manageWatchlist(int userId, int movieId, boolean add) {
        findUser(userId);
        MovieView movie = view(findMovie(movieId));
        WatchlistEntry existing = watchlistRepository.findByUserIdAndMovieId(userId, movieId).orElse(null);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("movieId", movieId);
        response.put("movieName", movie.movie().getMovieName());
        if (add) {
            if (existing != null) {
                throw alreadyInWatchlist();
            }
            // A movie that is already showing has nothing to wait for, so its alert stays off.
            boolean alertOn = movie.status() == ReleaseStatus.COMING_SOON;
            try {
                watchlistRepository.saveAndFlush(WatchlistEntry.builder()
                        .userId(userId)
                        .movieId(movieId)
                        .alertOn(alertOn)
                        .addedAt(clock.now())
                        .build());
            } catch (DataIntegrityViolationException ex) {
                throw alreadyInWatchlist();
            }
            response.put("action", "ADDED");
            response.put("alertOn", alertOn);
        } else {
            if (existing == null) {
                throw notFound("NOT_IN_WATCHLIST", "This movie is not in the watchlist.");
            }
            watchlistRepository.delete(existing);
            response.put("action", "REMOVED");
        }
        return response;
    }

    public List<Map<String, Object>> getWatchlist(int userId) {
        findUser(userId);
        List<Map<String, Object>> results = new ArrayList<>();
        for (WatchlistEntry entry : watchlistRepository.findByUserIdOrderByAddedAtDesc(userId)) {
            movieRepository.findById(entry.getMovieId()).ifPresent(movie -> {
                Map<String, Object> row = describe(view(movie));
                row.put("alertOn", entry.isAlertOn());
                results.add(row);
            });
        }
        return results;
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

    /** Shows the customer has a confirmed booking for. Uses BookingOrder, as a cancelled booking keeps its Ticket. */
    private List<Show> bookedShows(int userId) {
        return bookingRepository.findByUserIdAndStatus(userId, BookingStatus.CONFIRMED).stream()
                .map(booking -> showRepository.findById(booking.getShowId()).orElse(null))
                .filter(Objects::nonNull)
                .filter(show -> show.getMovie() != null)
                .toList();
    }

    private boolean hasEnded(Show show) {
        return endTime(show).isBefore(clock.now());
    }

    /** Reads the time from the show, not the booking, because Module 2 can move a show after it was booked. */
    private LocalDateTime endTime(Show show) {
        LocalTime start = show.getTime() != null ? show.getTime() : LocalTime.NOON;
        return toLocalDateTime(show.getDate()).toLocalDate().atTime(start)
                .plusMinutes((long) Math.ceil(show.getMovie().getDuration()));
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

    private static MovieDiscoveryException duplicateReview() {
        return new MovieDiscoveryException(HttpStatus.CONFLICT, "DUPLICATE_REVIEW", "You have already reviewed this movie.");
    }

    private static MovieDiscoveryException alreadyInWatchlist() {
        return new MovieDiscoveryException(HttpStatus.CONFLICT, "ALREADY_IN_WATCHLIST", "This movie is already in the watchlist.");
    }

    private static MovieDiscoveryException badRequest(String errorCode, String message) {
        return new MovieDiscoveryException(HttpStatus.BAD_REQUEST, errorCode, message);
    }

    private static MovieDiscoveryException notFound(String errorCode, String message) {
        return new MovieDiscoveryException(HttpStatus.NOT_FOUND, errorCode, message);
    }
}
