package com.example.bookmyshow;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ShowCancelRequest;
import com.example.bookmyshow.module2.dto.ShowChangeResponse;
import com.example.bookmyshow.module2.dto.ShowRescheduleRequest;
import com.example.bookmyshow.module2.repository.AffectedBookingRepository;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module4.dto.CancelBookingRequest;
import com.example.bookmyshow.module4.dto.CheckoutRequest;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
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

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.4 Show cancellation or rescheduling with affected-booking detection.
 *
 * Each test builds a hall with 4 seats and one show 30 days ahead at 14:00, then makes real bookings through
 * Module 4 (seat hold + sandbox checkout): two confirmed bookings (1A by user 1, 2A by user 2) and one booking
 * (1B) that the customer has already cancelled. Module 3 is merged, so customer alerts are sent through it.
 * Every test runs in a transaction that is rolled back afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module2ShowChangeIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private AffectedBookingRepository affectedBookingRepository;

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
    private int showId;
    private int staffUserId;
    private LocalDateTime showStart;
    private String bookingA;
    private String bookingB;
    private String cancelledBooking;

    @BeforeEach
    void setUp() {
        hall = Theater.builder()
                .name("M2 Change Hall")
                .location("M2-CHANGE-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        addSeat(hall, "1A", SeatType.CLASSIC);
        addSeat(hall, "1B", SeatType.CLASSIC);
        addSeat(hall, "2A", SeatType.PREMIUM);
        addSeat(hall, "2B", SeatType.PREMIUM);
        hall = theaterRepository.save(hall);

        movie = movieRepository.save(Movie.builder()
                .movieName("M2 Change Movie")
                .duration(120)
                .rating(8.0)
                .releaseDate(new Date())
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account (rolled back).
        staffUserId = authService.createAccount("M2 Show Change Staff",
                "m2-change-staff-" + UUID.randomUUID() + "@module2.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();

        showStart = LocalDate.now(clock).plusDays(30).atTime(14, 0);
        showId = schedule(showStart);

        bookingA = book(1, "1A");
        bookingB = book(2, "2A");
        cancelledBooking = book(1, "1B");
        bookingService.cancelBooking(cancelledBooking, new CancelBookingRequest("Customer changed plans"));
    }

    @Test
    void tcM204a_detectsOnlyConfirmedBookings() throws Exception {
        assertThat(hallOperationsService.detectAffectedBookings(showId))
                .containsExactlyInAnyOrder(bookingA, bookingB)
                .doesNotContain(cancelledBooking);

        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/affected-bookings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void tcM204b_cancelShowRefundsEveryBookingInFullAndFreesTheHall() throws Exception {
        ShowChangeResponse result = hallOperationsService.cancelShow(showId,
                ShowCancelRequest.builder().requestedByUserId(staffUserId).reason("Projector failure").build());

        assertThat(result.getChangeType()).isEqualTo("CANCELLED");
        assertThat(result.getAffectedBookings()).containsExactlyInAnyOrder(bookingA, bookingB);
        assertThat(result.getRefunds()).hasSize(2).allSatisfy(r -> assertThat(r.getRefundPercent()).isEqualTo(100));
        assertThat(result.getRefundFailures()).isEmpty();
        assertThat(result.getNotificationsSkipped()).isEqualTo(0); // Module 3 is merged, so every alert is sent

        // Module 4 now shows both bookings as cancelled
        assertThat(affectedBookingRepository.findByShowIdAndStatusOrderByCreatedAtAsc(showId, BookingStatus.CONFIRMED)).isEmpty();
        // The cancelled show no longer blocks the hall
        assertThat(hallOperationsService.hasSchedulingConflict(hall.getId(), showStart, 120, 20)).isFalse();
        // Every seat counts as blocked, so Module 4 refuses new holds
        assertThat(hallOperationsService.isSeatBlocked(showId, "2B")).isTrue();

        // Pricing refuses a cancelled show; cancelling twice is refused
        mockMvc.perform(get("/api/v1/module2/pricing/quote")
                        .param("showId", String.valueOf(showId))
                        .param("seatNo", "2B"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SHOW_CANCELLED"));
        postJson("/shows/" + showId + "/cancel", ShowCancelRequest.builder().requestedByUserId(staffUserId).reason("Again").build(),
                409, "SHOW_ALREADY_CANCELLED");

        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/seat-map"))
                .andExpect(jsonPath("$.showStatus").value("CANCELLED"));
        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/changes"))
                .andExpect(jsonPath("$[0].changeType").value("CANCELLED"))
                .andExpect(jsonPath("$[0].refundsIssued").value(2));
    }

    @Test
    void tcM204c_rescheduleMovesShowAndKeepsBookings() throws Exception {
        LocalDateTime newStart = showStart.plusDays(1).withHour(15);
        ShowChangeResponse result = hallOperationsService.rescheduleShow(showId,
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(newStart).reason("Hall maintenance").build());

        assertThat(result.getChangeType()).isEqualTo("RESCHEDULED");
        assertThat(result.getNewStartTime()).isEqualTo(newStart);
        assertThat(result.getAffectedBookings()).containsExactlyInAnyOrder(bookingA, bookingB);
        // Bookings stay confirmed
        assertThat(hallOperationsService.detectAffectedBookings(showId)).hasSize(2);
        // Old slot is free, new slot is taken
        assertThat(hallOperationsService.hasSchedulingConflict(hall.getId(), showStart, 120, 20)).isFalse();
        assertThat(hallOperationsService.hasSchedulingConflict(hall.getId(), newStart, 120, 20)).isTrue();

        mockMvc.perform(get("/api/v1/module2/shows/" + showId + "/seat-map"))
                .andExpect(jsonPath("$.showStatus").value("RESCHEDULED"));
    }

    @Test
    void tcM204d_rescheduleIgnoresItsOwnSlotButNotOtherShows() throws Exception {
        // Moving 30 minutes later overlaps only its own old slot, so it is allowed
        postJson("/shows/" + showId + "/reschedule",
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(showStart.plusMinutes(30)).build(), 200, null);

        // Moving onto another show is refused
        int otherShow = schedule(showStart.plusDays(2));
        postJson("/shows/" + showId + "/reschedule",
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(showStart.plusDays(2).plusMinutes(30)).build(),
                409, "SCHEDULING_CONFLICT");
        assertThat(otherShow).isPositive();
    }

    @Test
    void tcM204e_rejectsInvalidChanges() throws Exception {
        postJson("/shows/" + showId + "/reschedule",
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(showStart).build(), 400, "SAME_TIME");
        postJson("/shows/" + showId + "/reschedule",
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(LocalDateTime.now(clock).minusDays(1).withHour(14)).build(),
                400, "START_IN_PAST");
        postJson("/shows/" + showId + "/cancel", ShowCancelRequest.builder().requestedByUserId(staffUserId).reason(" ").build(), 400, "INVALID_REQUEST");
        postJson("/shows/999999/cancel", ShowCancelRequest.builder().requestedByUserId(staffUserId).reason("x").build(), 404, "SHOW_NOT_FOUND");

        // A cancelled show cannot be moved
        hallOperationsService.cancelShow(showId, ShowCancelRequest.builder().requestedByUserId(staffUserId).reason("Projector failure").build());
        postJson("/shows/" + showId + "/reschedule",
                ShowRescheduleRequest.builder().requestedByUserId(staffUserId).newStartTime(showStart.plusDays(1)).build(), 409, "SHOW_ALREADY_CANCELLED");
    }

    // ----- helpers -----

    private void postJson(String path, Object body, int expectedStatus, String expectedErrorCode) throws Exception {
        var result = mockMvc.perform(post("/api/v1/module2" + path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus));
        if (expectedErrorCode != null) {
            result.andExpect(jsonPath("$.errorCode").value(expectedErrorCode));
        }
    }

    /** Real Module 4 booking: hold the seat, then pay with the sandbox card. */
    private String book(int userId, String seatNo) {
        String holdToken = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId)
                .showId(showId)
                .seatNumbers(List.of(seatNo))
                .build()).getHoldToken();
        return bookingService.checkout(CheckoutRequest.builder()
                .holdToken(holdToken)
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("4242-4242")
                .combos(List.of())
                .build()).getBookingReference();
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
