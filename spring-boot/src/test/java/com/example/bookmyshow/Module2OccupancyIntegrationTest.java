package com.example.bookmyshow;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.dto.HallUtilisationResponse;
import com.example.bookmyshow.module2.dto.OccupancyResponse;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.dto.ShowCancelRequest;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module4.dto.CheckoutRequest;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.model.SeatHold;
import com.example.bookmyshow.module4.repository.SeatHoldRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.5 Automated hall occupancy and utilisation calculation.
 *
 * Each test builds a hall with 4 seats (1A, 1B classic; 2A, 2B premium) and a 120-minute movie,
 * with shows 30 days ahead. Bookings are made through Module 4 (seat hold + sandbox checkout).
 * Every test runs in a transaction that is rolled back afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module2OccupancyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private SeatHoldRepository seatHoldRepository;

    @Autowired
    private TheaterRepository theaterRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private AuthService authService;

    private Theater hall;
    private Movie movie;
    private LocalDate showDate;
    private int morningShow;
    private int staffUserId;

    @BeforeEach
    void setUp() {
        hall = Theater.builder()
                .name("M2 Occupancy Hall")
                .location("M2-OCC-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        addSeat(hall, "1A", SeatType.CLASSIC);
        addSeat(hall, "1B", SeatType.CLASSIC);
        addSeat(hall, "2A", SeatType.PREMIUM);
        addSeat(hall, "2B", SeatType.PREMIUM);
        hall = theaterRepository.save(hall);

        movie = movieRepository.save(Movie.builder()
                .movieName("M2 Occupancy Movie")
                .duration(120)
                .rating(8.0)
                .releaseDate(new Date())
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account (rolled back).
        staffUserId = authService.createAccount("M2 Occupancy Staff",
                "m2-occupancy-staff-" + UUID.randomUUID() + "@module2.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();

        showDate = LocalDate.now(clock).plusDays(30);
        morningShow = schedule(showDate.atTime(10, 0));
    }

    @Test
    void tcM205a_occupancyLeavesOutBlockedSeatsAndHeldSeats() throws Exception {
        book(1, List.of("1A"));                                       // 1 booked
        block("2B");                                                  // 1 blocked -> 3 sellable
        seatHoldRepository.save(activeHold("1B"));                   // 1 held (not booked yet)

        OccupancyResponse occupancy = hallOperationsService.getOccupancy(morningShow);
        assertThat(occupancy.getTotalSeats()).isEqualTo(4);
        assertThat(occupancy.getBlockedSeats()).isEqualTo(1);
        assertThat(occupancy.getSellableSeats()).isEqualTo(3);
        assertThat(occupancy.getBookedSeats()).isEqualTo(1);
        assertThat(occupancy.getHeldSeats()).isEqualTo(1);
        assertThat(occupancy.getAvailableSeats()).isEqualTo(1);
        assertThat(occupancy.getOccupancyPercent()).isEqualTo(33.3);  // 1 / 3
        assertThat(occupancy.getOccupancyLevel()).isEqualTo("MEDIUM");
        assertThat(occupancy.getConfirmedRevenue()).isGreaterThan(BigDecimal.ZERO);

        mockMvc.perform(get("/api/v1/module2/shows/" + morningShow + "/occupancy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occupancyPercent").value(33.3));
    }

    @Test
    void tcM205b_soldOutWhenEverySellableSeatIsBooked() {
        assertThat(hallOperationsService.calculateHallOccupancyRate(morningShow)).isEqualTo(0.0);
        assertThat(hallOperationsService.getOccupancy(morningShow).getOccupancyLevel()).isEqualTo("LOW");

        block("2B");
        book(1, List.of("1A", "1B", "2A"));

        assertThat(hallOperationsService.calculateHallOccupancyRate(morningShow)).isEqualTo(100.0);
        assertThat(hallOperationsService.getOccupancy(morningShow).getOccupancyLevel()).isEqualTo("SOLD_OUT");
    }

    @Test
    void tcM205c_hallUtilisationForADayLeavesOutCancelledShows() throws Exception {
        schedule(showDate.atTime(14, 0));
        int eveningShow = schedule(showDate.atTime(18, 0));
        hallOperationsService.cancelShow(eveningShow, ShowCancelRequest.builder().reason("Low demand").requestedByUserId(staffUserId).build());
        book(1, List.of("1A", "1B"));                                 // morning show 50%

        HallUtilisationResponse day = hallOperationsService.getHallUtilisation(hall.getId(), showDate);
        assertThat(day.getOpeningMinutes()).isEqualTo(900);          // 09:00-24:00
        assertThat(day.getShowCount()).isEqualTo(2);
        assertThat(day.getCancelledShows()).isEqualTo(1);
        assertThat(day.getScreeningMinutes()).isEqualTo(240);        // 2 x 120
        assertThat(day.getCleaningMinutes()).isEqualTo(40);          // 2 x 20
        assertThat(day.getIdleMinutes()).isEqualTo(620);
        assertThat(day.getUtilisationPercent()).isEqualTo(26.7);     // 240 / 900
        assertThat(day.getAverageOccupancyPercent()).isEqualTo(25.0); // (50 + 0) / 2

        mockMvc.perform(get("/api/v1/module2/theaters/" + hall.getId() + "/utilisation")
                        .param("date", showDate.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.utilisationPercent").value(26.7))
                .andExpect(jsonPath("$.shows.length()").value(2));
    }

    @Test
    void tcM205d_cancelledShowAndErrors() throws Exception {
        hallOperationsService.cancelShow(morningShow, ShowCancelRequest.builder().reason("Projector failure").requestedByUserId(staffUserId).build());
        OccupancyResponse cancelled = hallOperationsService.getOccupancy(morningShow);
        assertThat(cancelled.getOccupancyLevel()).isEqualTo("CANCELLED");
        assertThat(cancelled.getOccupancyPercent()).isEqualTo(0.0);

        mockMvc.perform(get("/api/v1/module2/shows/999999/occupancy"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHOW_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/module2/theaters/999999/utilisation").param("date", showDate.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("THEATER_NOT_FOUND"));
    }

    // ----- helpers -----

    private void book(int userId, List<String> seats) {
        String holdToken = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId)
                .showId(morningShow)
                .seatNumbers(seats)
                .build()).getHoldToken();
        bookingService.checkout(CheckoutRequest.builder()
                .holdToken(holdToken)
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("4242-4242")
                .combos(List.of())
                .build());
    }

    private void block(String seatNo) {
        hallOperationsService.changeSeatBlocks(morningShow, SeatBlockRequest.builder()
                .seatNos(List.of(seatNo)).reason("MAINTENANCE").blocked(true).requestedByUserId(staffUserId).build());
    }

    private SeatHold activeHold(String seatNo) {
        LocalDateTime now = LocalDateTime.now(clock);
        return SeatHold.builder()
                .holdToken("M2-OCC-" + UUID.randomUUID())
                .userId(2)
                .showId(morningShow)
                .seatNumbers(seatNo)
                .seatSubtotal(new BigDecimal("18.00"))
                .status(HoldStatus.ACTIVE)
                .createdAt(now)
                .expiresAt(now.plusMinutes(5))
                .build();
    }

    private int schedule(LocalDateTime start) {
        return hallOperationsService.scheduleShow(ScheduleShowRequest.builder()
                .theaterId(hall.getId())
                .movieId(movie.getId())
                .startTime(start)
                .classicPrice(18)
                .premiumPrice(28)
                .requestedByUserId(staffUserId)
                .build()).getShowId();
    }

    private void addSeat(Theater theater, String seatNo, SeatType type) {
        TheaterSeat seat = new TheaterSeat();
        seat.setSeatNo(seatNo);
        seat.setSeatType(type);
        seat.setTheater(theater);
        theater.getTheaterSeatList().add(seat);
    }
}
