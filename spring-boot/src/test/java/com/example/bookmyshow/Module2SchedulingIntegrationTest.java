package com.example.bookmyshow;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.repository.HallShowRepository;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.1 Showtime conflict and cleaning-buffer validation.
 *
 * Each test builds its own hall (4 seats), a 120-minute movie and one existing show 30 days ahead at 14:00,
 * so results do not depend on today's date or on the Module 4 sample data.
 * With the default 20-minute cleaning gap the hall is busy from 14:00 until 16:20.
 * Every test runs in a transaction that is rolled back afterwards, so no test data is left behind.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module2SchedulingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private TheaterRepository theaterRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private HallShowRepository hallShowRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private AuthService authService;

    private Theater hall;
    private Movie movie;
    private LocalDateTime existingStart;
    private int existingShowId;
    private int staffUserId;

    @BeforeEach
    void setUp() {
        hall = theaterRepository.save(newHall("M2 Test Hall", true));

        movie = movieRepository.save(Movie.builder()
                .movieName("M2 Test Movie")
                .duration(120)
                .rating(8.0)
                .releaseDate(new Date())
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account (rolled back).
        staffUserId = authService.createAccount("M2 Scheduling Staff",
                "m2-scheduling-staff-" + UUID.randomUUID() + "@module2.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();

        existingStart = LocalDate.now(clock).plusDays(30).atTime(14, 0);
        ScheduledShowResponse existing = hallOperationsService.scheduleShow(request(existingStart));
        existingShowId = existing.getShowId();
    }

    @Test
    void tcM201a_detectsOverlapIncludingCleaningBuffer() {
        int id = hall.getId();
        // Starts during the existing show
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.plusMinutes(60), 120, 20)).isTrue();
        // 16:19 is still inside the cleaning gap (show ends 16:00, hall busy until 16:20)
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.plusMinutes(139), 120, 20)).isTrue();
        // 16:20 is exactly when the hall is free again
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.plusMinutes(140), 120, 20)).isFalse();
        // A show before it must also leave the cleaning gap: 11:40 ends 13:40, hall free at 14:00
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.minusMinutes(140), 120, 20)).isFalse();
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.minusMinutes(139), 120, 20)).isTrue();
        // With no cleaning gap, 16:00 is allowed
        assertThat(hallOperationsService.hasSchedulingConflict(id, existingStart.plusMinutes(120), 120, 0)).isFalse();
    }

    @Test
    void tcM201b_sameTimeInAnotherHallIsNotAClash() {
        Theater otherHall = theaterRepository.save(newHall("M2 Other Hall", false));
        assertThat(hallOperationsService.hasSchedulingConflict(otherHall.getId(), existingStart, 120, 20)).isFalse();
    }

    @Test
    void tcM201c_checkEndpointReportsTheClashingShow() throws Exception {
        mockMvc.perform(post("/api/v1/module2/schedule/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(existingStart.plusMinutes(60)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conflict").value(true))
                .andExpect(jsonPath("$.conflictingShowId").value(existingShowId))
                .andExpect(jsonPath("$.durationMinutes").value(120))
                .andExpect(jsonPath("$.bufferMinutes").value(20));

        mockMvc.perform(post("/api/v1/module2/schedule/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(existingStart.plusMinutes(140)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conflict").value(false));
    }

    @Test
    void tcM201d_scheduleEndpointRejectsClashWith409() throws Exception {
        long showsBefore = hallShowRepository.findByTheater_Id(hall.getId()).size();

        mockMvc.perform(post("/api/v1/module2/shows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(existingStart.plusMinutes(30)))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SCHEDULING_CONFLICT"));

        assertThat(hallShowRepository.findByTheater_Id(hall.getId())).hasSize((int) showsBefore);
    }

    @Test
    void tcM201e_scheduleEndpointCreatesShowWithSeatsAtBasePrices() throws Exception {
        String body = mockMvc.perform(post("/api/v1/module2/shows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(existingStart.plusHours(3)))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seatCount").value(4))
                .andExpect(jsonPath("$.durationMinutes").value(120))
                .andReturn().getResponse().getContentAsString();

        int newShowId = objectMapper.readValue(body, ScheduledShowResponse.class).getShowId();
        Show saved = hallShowRepository.findById(newShowId).orElseThrow();
        assertThat(saved.getShowSeatList()).hasSize(4);
        for (ShowSeat seat : saved.getShowSeatList()) {
            assertThat(seat.isAvailable()).isTrue();
            assertThat(seat.getPrice()).isEqualTo(seat.getSeatType() == SeatType.PREMIUM ? 28 : 18);
        }
    }

    @Test
    void tcM201f_rejectsInvalidRequests() throws Exception {
        // Start time in the past
        postShow(request(LocalDateTime.now(clock).minusDays(1).withHour(14)), 400, "START_IN_PAST");
        // Before opening time (09:00)
        postShow(request(existingStart.withHour(7)), 400, "OUTSIDE_OPERATING_HOURS");
        // Premium cheaper than classic
        ScheduleShowRequest badPrice = request(existingStart.plusHours(3));
        badPrice.setPremiumPrice(10);
        postShow(badPrice, 400, "INVALID_PRICE");
        // Cleaning gap above the 120-minute limit
        ScheduleShowRequest badBuffer = request(existingStart.plusHours(3));
        badBuffer.setBufferMinutes(500);
        postShow(badBuffer, 400, "INVALID_BUFFER");
        // Unknown hall
        ScheduleShowRequest unknownHall = request(existingStart.plusHours(3));
        unknownHall.setTheaterId(999_999);
        postShow(unknownHall, 404, "THEATER_NOT_FOUND");
        // Hall with no seats
        ScheduleShowRequest emptyHall = request(existingStart.plusHours(3));
        emptyHall.setTheaterId(theaterRepository.save(newHall("M2 Empty Hall", false)).getId());
        postShow(emptyHall, 400, "NO_SEATS");
    }

    @Test
    void tcM201g_overviewListsHallsMoviesAndShowsForTheDemoPage() throws Exception {
        mockMvc.perform(get("/api/v1/module2/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.halls").isArray())
                .andExpect(jsonPath("$.movies").isArray())
                .andExpect(jsonPath("$.shows[?(@.showId == " + existingShowId + ")].status").value("SCHEDULED"));
    }

    // ----- helpers -----

    private void postShow(ScheduleShowRequest request, int expectedStatus, String expectedErrorCode) throws Exception {
        mockMvc.perform(post("/api/v1/module2/shows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.errorCode").value(expectedErrorCode));
    }

    private ScheduleShowRequest request(LocalDateTime start) {
        return ScheduleShowRequest.builder()
                .theaterId(hall.getId())
                .movieId(movie.getId())
                .startTime(start)
                .classicPrice(18)
                .premiumPrice(28)
                .requestedByUserId(staffUserId)
                .build();
    }

    /** A hall with a unique location (location is unique in the original Theater table). */
    private Theater newHall(String name, boolean withSeats) {
        Theater theater = Theater.builder()
                .name(name)
                .location("M2-TEST-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        if (withSeats) {
            addSeat(theater, "1A", SeatType.CLASSIC);
            addSeat(theater, "1B", SeatType.CLASSIC);
            addSeat(theater, "2A", SeatType.PREMIUM);
            addSeat(theater, "2B", SeatType.PREMIUM);
        }
        return theater;
    }

    private void addSeat(Theater theater, String seatNo, SeatType type) {
        TheaterSeat seat = new TheaterSeat();
        seat.setSeatNo(seatNo);
        seat.setSeatType(type);
        seat.setTheater(theater);
        theater.getTheaterSeatList().add(seat);
    }
}
