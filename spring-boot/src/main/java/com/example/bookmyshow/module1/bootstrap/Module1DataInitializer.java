package com.example.bookmyshow.module1.bootstrap;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.enums.AgeRating;
import com.example.bookmyshow.module1.model.MovieProfile;
import com.example.bookmyshow.module1.repository.MovieProfileRepository;
import com.example.bookmyshow.module1.service.Module1Clock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;

import static com.example.bookmyshow.Enums.Genre.*;
import static com.example.bookmyshow.Enums.Language.*;
import static com.example.bookmyshow.module1.enums.AgeRating.*;

/**
 * Adds Module 1's sample data. It waits for ApplicationReadyEvent so that Module 4's DataInitializer runs first
 * and keeps its IDs (users 1-2, movies 1-2). Except for Dune and Interstellar, the titles are made up,
 * and all age ratings are sample values.
 */
@Component
public class Module1DataInitializer {

    private final MovieRepository movieRepository;
    private final UserRepository userRepository;
    private final MovieProfileRepository profileRepository;
    private final Module1Clock clock;

    public Module1DataInitializer(MovieRepository movieRepository, UserRepository userRepository,
                                  MovieProfileRepository profileRepository, Module1Clock clock) {
        this.movieRepository = movieRepository;
        this.userRepository = userRepository;
        this.profileRepository = profileRepository;
        this.clock = clock;
    }

    /** Runs before Module 5's optional admin account is created, so the demo child is always user 3. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(1)
    @Transactional
    public void seed() {
        if (profileRepository.count() > 0) {
            return;
        }
        LocalDateTime now = clock.now();

        // Seeded by Module 4, so only the profile is added here.
        addProfile(movieRepository.findByMovieName("Dune: Part Two"), P12, now.plusDays(30));
        addProfile(movieRepository.findByMovieName("Interstellar IMAX"), P12, now.plusDays(14));

        LocalDateTime until = now.plusDays(30);
        addMovie("Star Harbour", SCIFICTION, ENGLISH, 7.4, P12, now.minusDays(10), until);
        addMovie("Orbit of Ash", SCIFICTION, TAMIL, 8.1, AGE_16, now.minusDays(5), until);
        addMovie("The Quiet House", HORROR, ENGLISH, 7.9, AGE_18, now.minusDays(12), until);
        addMovie("Night Ferry", HORROR, TAMIL, 6.8, AGE_16, now.minusDays(8), until);
        addMovie("Paper Kites", ROMANTIC, HINDI, 7.2, U, now.minusDays(15), until);
        addMovie("Laugh Track", COMEDY, ENGLISH, 6.5, P12, now.minusDays(7), until);
        addMovie("Iron Monsoon", ACTION, TAMIL, 8.3, AGE_16, now.minusDays(4), until);
        addMovie("Little Comet", ANIMATED, ENGLISH, 8.0, U, now.minusDays(9), until);
        addMovie("Comet Riders", SCIFICTION, ENGLISH, 7.8, P12, now.plusHours(3), now.plusDays(60));
        addMovie("Ocean Archive", DOCUMENTARY, ENGLISH, 8.6, U, now.minusDays(200), now.minusDays(100));

        // User 3, for the age checks. Every seeded user needs an age: the original /user/getOlderUser fails on a blank one.
        userRepository.save(User.builder().name("Demo Child").age(11).email("child@example.com").build());
    }

    private void addMovie(String name, Genre genre, Language language, double rating, AgeRating ageRating,
                          LocalDateTime released, LocalDateTime showingUntil) {
        Movie movie = movieRepository.save(Movie.builder()
                .movieName(name)
                .genre(genre)
                .language(language)
                .rating(rating)
                .duration(120)
                .releaseDate(Date.from(released.atZone(clock.zone()).toInstant()))
                .showList(new ArrayList<>())
                .build());
        addProfile(movie, ageRating, showingUntil);
    }

    private void addProfile(Movie movie, AgeRating ageRating, LocalDateTime showingUntil) {
        if (movie != null) {
            profileRepository.save(MovieProfile.builder()
                    .movieId(movie.getId())
                    .ageRating(ageRating)
                    .showingUntil(showingUntil)
                    .build());
        }
    }
}
