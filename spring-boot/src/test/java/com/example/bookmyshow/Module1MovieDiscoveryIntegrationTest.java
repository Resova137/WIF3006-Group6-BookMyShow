package com.example.bookmyshow;

import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.service.MovieDiscoveryServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 1 (Abdul Hafiz, 22001157). Bookings are made through the real Module 4 service.
 * Module 3 is mocked because it is not built yet. Every test is rolled back afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bmsdb_module1;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class Module1MovieDiscoveryIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private MovieDiscoveryServiceImpl service;
    @Autowired private MovieRepository movieRepository;
    @Autowired private UserRepository userRepository;

    // M1.5

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
            // age, U (Paper Kites), P12 (Dune), 16 (Orbit of Ash), 18 (The Quiet House)
            "11,   ALLOWED, GUARDIAN_REQUIRED, BLOCKED, BLOCKED",
            "12,   ALLOWED, ALLOWED,           BLOCKED, BLOCKED",
            "15,   ALLOWED, ALLOWED,           BLOCKED, BLOCKED",
            "16,   ALLOWED, ALLOWED,           ALLOWED, BLOCKED",
            "17,   ALLOWED, ALLOWED,           ALLOWED, BLOCKED",
            "18,   ALLOWED, ALLOWED,           ALLOWED, ALLOWED",
            "none, ALLOWED, GUARDIAN_REQUIRED, BLOCKED, BLOCKED",
            "-1,   ALLOWED, GUARDIAN_REQUIRED, BLOCKED, BLOCKED",
            "121,  ALLOWED, GUARDIAN_REQUIRED, BLOCKED, BLOCKED"
    })
    void tcM113_ageTable(Integer age, String u, String p12, String sixteen, String eighteen) {
        int userId = userRepository.save(User.builder().name("Age test").age(age).build()).getId();
        int unrated = movieRepository.save(Movie.builder().movieName("Unrated").releaseDate(new Date()).build()).getId();
        assertDecision(userId, movieId("Paper Kites"), u);
        assertDecision(userId, movieId("Dune: Part Two"), p12);
        assertDecision(userId, movieId("Orbit of Ash"), sixteen);
        assertDecision(userId, movieId("The Quiet House"), eighteen);
        assertDecision(userId, unrated, eighteen);
    }

    @Test
    void unknownUserOrMovieReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/module1/users/999/movies/1/age-check"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/module1/users/1/movies/999/age-check"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("MOVIE_NOT_FOUND"));
    }

    private void assertDecision(int userId, int movieId, String expected) {
        assertThat(service.checkAgeEligibility(userId, movieId))
                .containsEntry("decision", expected)
                .containsEntry("eligible", !"BLOCKED".equals(expected));
    }

    private int movieId(String name) {
        return movieRepository.findByMovieName(name).getId();
    }
}
