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
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.repository.HallShowRepository;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.exception.BookingConflictException;
import com.example.bookmyshow.module4.model.SeatHold;
import com.example.bookmyshow.module4.repository.SeatHoldRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.2 Interactive seat map with maintenance or VIP seat blocking.
 *
 * Each test builds its own hall with 4 seats (1A, 1B classic; 2A, 2B premium) and one show 30 days ahead.
 * Every test runs in a transaction that is rolled back afterwards, so no blocks or holds are left behind
 * for the Module 4 tests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module2SeatBlockingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private TheaterRepository theaterRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private HallShowRepository hallShowRepository;

    @Autowired
    private SeatHoldRepository seatHoldRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private AuthService authService;

    private int showId;
    private int staffUserId;

    @BeforeEach
    void setUp() {
        Theater hall = Theater.builder()
                .name("M2 Seat Hall")
                .location("M2-SEAT-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        addSeat(hall, "1A", SeatType.CLASSIC);
        addSeat(hall, "1B", SeatType.CLASSIC);
        addSeat(hall, "2A", SeatType.PREMIUM);
        addSeat(hall, "2B", SeatType.PREMIUM);
        hall = theaterRepository.save(hall);

        Movie movie = movieRepository.save(Movie.builder()
                .movieName("M2 Seat Movie")
                .duration(120)
                .rating(8.0)
                .releaseDate(new Date())
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account (rolled back).
        staffUserId = authService.createAccount("M2 Seat Blocking Staff",
                "m2-seat-staff-" + UUID.randomUUID() + "@module2.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();

        showId = hallOperationsService.scheduleShow(ScheduleShowRequest.builder()
                .theaterId(hall.getId())
                .movieId(movie.getId())
                .startTime(LocalDate.now(clock).plusDays(30).atTime(14, 0))
                .classicPrice(18)
                .premiumPrice(28)
                .requestedByUserId(staffUserId)
                .build()).getShowId();
    }

    @Test
    void tcM202a_blockSeatsAndSeeThemOnTheSeatMap() throws Exception {
        postBlock(block(List.of("1A"), "MAINTENANCE"), 200, null);
        postBlock(block(List.of("2a "), "vip"), 200, null); // seat and reason are normalised

        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/seat-map"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalSeats").value(4))
                .andExpect(jsonPath("$.availableSeats").value(2))
                .andExpect(jsonPath("$.blockedSeats").value(2))
                .andExpect(jsonPath("$.rows[0].row").value("1"))
                .andExpect(jsonPath("$.rows[0].seats[0].seatNo").value("1A"))
                .andExpect(jsonPath("$.rows[0].seats[0].state").value("BLOCKED_MAINTENANCE"))
                .andExpect(jsonPath("$.rows[1].seats[0].seatNo").value("2A"))
                .andExpect(jsonPath("$.rows[1].seats[0].state").value("BLOCKED_VIP"));

        assertThat(hallOperationsService.isSeatBlocked(showId, "1A")).isTrue();
        assertThat(hallOperationsService.isSeatBlocked(showId, "1B")).isFalse();
    }

    @Test
    void tcM202b_cannotBlockBookedSeatAndNothingChanges() throws Exception {
        Show show = hallShowRepository.findById(showId).orElseThrow();
        ShowSeat seat1B = show.getShowSeatList().stream().filter(s -> s.getSeatNo().equals("1B")).findFirst().orElseThrow();
        seat1B.setAvailable(false); // simulate a sold seat
        hallShowRepository.save(show);

        postBlock(block(List.of("1A", "1B"), "MAINTENANCE"), 409, "SEAT_ALREADY_BOOKED");
        // All-or-nothing: 1A must not have been blocked either
        assertThat(hallOperationsService.isSeatBlocked(showId, "1A")).isFalse();
    }

    @Test
    void tcM202c_cannotBlockSeatHeldByCustomerButExpiredHoldIsIgnored() throws Exception {
        LocalDateTime now = LocalDateTime.now(clock);
        seatHoldRepository.save(hold("2B", now.plusMinutes(5)));   // active hold
        seatHoldRepository.save(hold("2A", now.minusMinutes(1)));  // expired hold

        postBlock(block(List.of("2B"), "VIP"), 409, "SEAT_HELD");
        postBlock(block(List.of("2A"), "VIP"), 200, null);

        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/seat-map"))
                .andExpect(jsonPath("$.heldSeats").value(1));
    }

    @Test
    void tcM202d_unblockAndDuplicateRules() throws Exception {
        postBlock(block(List.of("1A"), "MAINTENANCE"), 200, null);
        postBlock(block(List.of("1A"), "MAINTENANCE"), 409, "ALREADY_BLOCKED");

        SeatBlockRequest unblock = SeatBlockRequest.builder().seatNos(List.of("1A")).blocked(false)
                .requestedByUserId(staffUserId).build();
        postBlock(unblock, 200, null);
        assertThat(hallOperationsService.isSeatBlocked(showId, "1A")).isFalse();
        postBlock(unblock, 409, "NOT_BLOCKED");

        // History keeps the released block as an audit record
        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/seat-blocks/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].seatNo").value("1A"))
                .andExpect(jsonPath("$[0].active").value(false));
    }

    @Test
    void tcM202e_rejectsInvalidRequests() throws Exception {
        postBlock(block(List.of("9Z"), "MAINTENANCE"), 400, "INVALID_SEAT_NO");
        postBlock(block(List.of("1A"), "BROKEN"), 400, "INVALID_BLOCK_REASON");
        postBlock(block(List.of("1A"), null), 400, "INVALID_BLOCK_REASON");

        mockMvc.perform(post("/api/v1/module2/shows/999999/seat-blocks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(block(List.of("1A"), "VIP"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHOW_NOT_FOUND"));
    }

    @Test
    void tcM202f_module4RefusesToHoldABlockedSeat() throws Exception {
        postBlock(block(List.of("1A"), "MAINTENANCE"), 200, null);

        assertThatThrownBy(() -> bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(1)
                .showId(showId)
                .seatNumbers(List.of("1A"))
                .build()))
                .isInstanceOf(BookingConflictException.class)
                .satisfies(ex -> assertThat(((BookingConflictException) ex).getErrorCode()).isEqualTo("SEAT_BLOCKED"));
    }

    // ----- helpers -----

    private void postBlock(SeatBlockRequest request, int expectedStatus, String expectedErrorCode) throws Exception {
        var result = mockMvc.perform(post("/api/v1/module2/shows/" + showId + "/seat-blocks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().is(expectedStatus));
        if (expectedErrorCode != null) {
            result.andExpect(jsonPath("$.errorCode").value(expectedErrorCode));
        }
    }

    private SeatBlockRequest block(List<String> seats, String reason) {
        return SeatBlockRequest.builder().seatNos(seats).reason(reason).note("test").blocked(true)
                .requestedByUserId(staffUserId).build();
    }

    private SeatHold hold(String seatNo, LocalDateTime expiresAt) {
        return SeatHold.builder()
                .holdToken("M2-TEST-" + UUID.randomUUID())
                .userId(1)
                .showId(showId)
                .seatNumbers(seatNo)
                .seatSubtotal(new BigDecimal("28.00"))
                .status(HoldStatus.ACTIVE)
                .createdAt(LocalDateTime.now(clock).minusMinutes(10))
                .expiresAt(expiresAt)
                .build();
    }

    private void addSeat(Theater theater, String seatNo, SeatType type) {
        TheaterSeat seat = new TheaterSeat();
        seat.setSeatNo(seatNo);
        seat.setSeatType(type);
        seat.setTheater(theater);
        theater.getTheaterSeatList().add(seat);
    }
}
