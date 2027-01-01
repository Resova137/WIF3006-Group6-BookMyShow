package com.example.bookmyshow;

import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.exception.MovieDiscoveryException;
import com.example.bookmyshow.module1.service.Module1Clock;
import com.example.bookmyshow.module1.service.MovieDiscoveryServiceImpl;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module4.dto.CancelBookingRequest;
import com.example.bookmyshow.module4.dto.CheckoutRequest;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.dto.SeatHoldResponse;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    private static final int CUSTOMER = 1;
    private static final int CHILD = 3;
    private static final int INTERSTELLAR_SHOW = 3;

    @Autowired private MockMvc mockMvc;
    @Autowired private MovieDiscoveryServiceImpl service;
    @Autowired private BookingLifecycleService bookingService;
    @Autowired private MovieRepository movieRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private Module1Clock clock;
    @Autowired private AuthService authService;
    @MockBean private NotificationAnalyticsService module3;

    @AfterEach
    void resetClock() {
        clock.setOffsetHours(0);
    }

    // M1.1

    @Test
    void tcM101_searchRanksByMatchScore() {
        List<Map<String, Object>> movies = service.searchMovies("scifiction", "english", 8.0, "now_showing");
        assertThat(movies).extracting(m -> m.get("movieName")).containsExactly(
                "Interstellar IMAX", "Dune: Part Two", "Star Harbour", "Orbit of Ash", "Comet Riders");
        assertThat(movies).extracting(m -> m.get("matchScore")).containsExactly(100.0, 100.0, 90.0, 70.0, 70.0);
    }

    @Test
    void tcM102_searchRelaxesLeastImportantFiltersFirst() throws Exception {
        mockMvc.perform(get("/api/v1/module1/movies/search?genre=ROMANTIC&language=TAMIL&releaseStatus=COMING_SOON&minRating=8"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.relaxedFilters[0]").value("minRating"))
                .andExpect(jsonPath("$.relaxedFilters[1]").value("releaseStatus"))
                .andExpect(jsonPath("$.relaxedFilters[2]").value("language"))
                .andExpect(jsonPath("$.movies.length()").value(1))
                .andExpect(jsonPath("$.movies[0].movieName").value("Paper Kites"));
    }

    @Test
    void tcM103_searchNoMatchNoFiltersAndInvalidFilter() throws Exception {
        assertThat(service.searchAndRank("ANIME", null, null, null))
                .containsEntry("result", "NO_MATCH").containsEntry("movies", List.of());
        assertThat(service.searchMovies(null, null, null, null))
                .extracting(m -> m.get("movieName")).hasSize(11).doesNotContain("Ocean Archive");
        for (String bad : List.of("genre=WESTERN", "minRating=11", "releaseStatus=SOON")) {
            mockMvc.perform(get("/api/v1/module1/movies/search?" + bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_FILTER"));
        }
    }

    // M1.2

    @Test
    void tcM104_105_reviewAcceptedOnceAndRatingRecalculated() throws Exception {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1A");
        clock.setOffsetHours(6);
        String body = "{\"userId\":1,\"movieId\":2,\"score\":10,\"comment\":\"Great\"}";

        mockMvc.perform(post("/api/v1/module1/reviews").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.oldRating").value(9.0))
                .andExpect(jsonPath("$.newRating").value(9.17))
                .andExpect(jsonPath("$.reviewCount").value(1));
        mockMvc.perform(post("/api/v1/module1/reviews").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_REVIEW"));
        assertThat(service.getReviews(2)).hasSize(1);
    }

    @Test
    void tcM106_cancelledBookingCannotReview() {
        String reference = book(CUSTOMER, INTERSTELLAR_SHOW, "1B");
        bookingService.cancelBooking(reference, new CancelBookingRequest("Changed plans"));
        clock.setOffsetHours(6);
        assertError("NOT_VERIFIED_VIEWER", () -> service.submitVerifiedReview(CUSTOMER, 2, 8, null));
    }

    @Test
    void tcM107_reviewBeforeShowEndsOrWithBadScoreIsRejected() {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1C");
        assertError("SHOW_NOT_ENDED", () -> service.submitVerifiedReview(CUSTOMER, 2, 8, null));
        assertError("INVALID_SCORE", () -> service.submitVerifiedReview(CUSTOMER, 2, 11, null));
    }

    // M1.3

    @Test
    void tcM108_newCustomerGetsTopRated() {
        List<Map<String, Object>> movies = service.recommendMovies(CUSTOMER, 5);
        assertThat(movies).extracting(m -> m.get("movieName")).containsExactly(
                "Interstellar IMAX", "Dune: Part Two", "Iron Monsoon", "Orbit of Ash", "Little Comet");
        assertThat(movies).allSatisfy(m -> assertThat(m).containsEntry("reason", "Top rated"));
    }

    @Test
    void tcM109_recommendationsFollowWatchHistory() {
        book(CUSTOMER, INTERSTELLAR_SHOW, "1D");
        clock.setOffsetHours(6);
        List<Map<String, Object>> movies = service.recommendMovies(CUSTOMER, 5);
        assertThat(movies).extracting(m -> m.get("movieName")).containsExactly(
                "Dune: Part Two", "Comet Riders", "Star Harbour", "Orbit of Ash", "Little Comet");
        assertThat(movies).extracting(m -> m.get("score")).containsExactly(96.4, 93.4, 92.2, 74.3, 44.0);
        assertThat(movies.get(0)).containsEntry("reason", "You watched 1 SCIFICTION movie(s)");
    }

    @Test
    void tcM110_childNeverGetsMoviesRated16Or18() {
        List<Map<String, Object>> movies = service.recommendMovies(CHILD, 20);
        assertThat(movies).isNotEmpty().extracting(m -> m.get("ageRating")).containsOnly("U", "P12");
        assertThat(movies).allSatisfy(m ->
                assertThat(m.get("guardianRequired")).isEqualTo("P12".equals(m.get("ageRating"))));
    }

    // M1.4

    /**
     * Module 5 is present, so sending alerts needs a real CINEMA_STAFF account. It is created through Module 5's
     * own account service and rolled back with the test; the real role check still runs.
     */
    private int staffUserId() {
        return authService.createAccount("Module 1 Staff", "m1-staff@module1.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();
    }

    @Test
    void tcM111_alertIsSentOnlyOnce() {
        int staff = staffUserId();
        int cometRiders = movieId("Comet Riders");
        assertThat(service.manageWatchlist(CUSTOMER, cometRiders, true)).containsEntry("alertOn", true);
        assertError("ALREADY_IN_WATCHLIST", () -> service.manageWatchlist(CUSTOMER, cometRiders, true));
        assertThat(service.manageWatchlist(CUSTOMER, movieId("Star Harbour"), true)).containsEntry("alertOn", false);

        assertError("STAFF_ID_REQUIRED", () -> service.sendNowShowingAlerts(null));
        assertError("ACCESS_DENIED", () -> service.sendNowShowingAlerts(CUSTOMER));
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 0, "stored", 0, "skipped", 0));
        clock.setOffsetHours(6);
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 1, "stored", 0, "skipped", 0));
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 0, "stored", 0, "skipped", 1));
        verify(module3, times(1)).dispatchSimulatedNotification(eq(CUSTOMER), any(), eq("NOW_SHOWING"), any());
    }

    @Test
    void tcM112_alertIsStoredWhenModule3FailsAndSentLater() {
        int staff = staffUserId();
        when(module3.dispatchSimulatedNotification(anyInt(), any(), any(), any()))
                .thenThrow(new IllegalStateException("Module 3 is down"));
        service.manageWatchlist(CUSTOMER, movieId("Comet Riders"), true);
        clock.setOffsetHours(6);
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 0, "stored", 1, "skipped", 0));
        assertThat(service.getAlerts(CUSTOMER)).singleElement()
                .satisfies(alert -> assertThat(alert.getStatus()).hasToString("STORED"));
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 0, "stored", 1, "skipped", 0));

        reset(module3); // Module 3 works again
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 1, "stored", 0, "skipped", 0));
        assertThat(service.sendNowShowingAlerts(staff)).isEqualTo(Map.of("sent", 0, "stored", 0, "skipped", 1));
        verify(module3, times(1)).dispatchSimulatedNotification(eq(CUSTOMER), any(), eq("NOW_SHOWING"), any());
        assertThat(service.getAlerts(CUSTOMER)).singleElement()
                .satisfies(alert -> assertThat(alert.getStatus()).hasToString("SENT"));
    }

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

    private void assertError(String errorCode, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(MovieDiscoveryException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(errorCode));
    }

    private int movieId(String name) {
        return movieRepository.findByMovieName(name).getId();
    }

    private String book(int userId, int showId, String seat) {
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(userId).showId(showId).seatNumbers(List.of(seat)).build());
        return bookingService.checkout(CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-1234")
                .build()).getBookingReference();
    }
}
