package com.example.bookmyshow;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ShowCancelRequest;
import com.example.bookmyshow.module2.dto.ShowRescheduleRequest;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module4.dto.CancelBookingRequest;
import com.example.bookmyshow.module4.dto.CheckoutRequest;
import com.example.bookmyshow.module4.dto.CheckoutResponse;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.dto.SeatHoldResponse;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module4.repository.ShowSeatRepository;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Live cross-module integration tests pairing the real Module 2 (HallOperationsServiceImpl)
 * and real Module 4 (BookingLifecycleServiceImpl) beans on an isolated H2 database:
 * - Active Module 4 seat hold rejected at checkout (HTTP 409 SEAT_BLOCKED) after M2 cancels the show.
 * - Live rescheduled Show start time reflected in Module 4 booking lookups and cancelBooking refund tiers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bmsdb_m4m2_live;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "bms.hall.dynamic-pricing-enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Module4Module2LiveIntegrationTest {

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
    private BookingOrderRepository bookingOrderRepository;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private AuthService authService;

    private Theater hall;
    private Movie movie;
    private int staffUserId;

    @BeforeEach
    void setUpHallAndMovie() {
        hall = Theater.builder()
                .name("M4-M2 Live Integration Hall")
                .location("M4M2-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        addSeat(hall, "1A", SeatType.CLASSIC);
        addSeat(hall, "1B", SeatType.CLASSIC);
        addSeat(hall, "2A", SeatType.PREMIUM);
        hall = theaterRepository.save(hall);

        movie = movieRepository.save(Movie.builder()
                .movieName("Live Integration Movie " + UUID.randomUUID().toString().substring(0, 6))
                .duration(120)
                .rating(8.4)
                .releaseDate(new Date())
                .genre(Genre.ACTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account.
        staffUserId = authService.createAccount("M4-M2 Live Staff",
                "m4m2-live-staff-" + UUID.randomUUID() + "@module4.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();
    }

    @Test
    void activeHoldOnM2CancelledShowIsRejectedAtCheckoutWith409SeatBlocked() throws Exception {
        LocalDateTime start = LocalDate.now(clock).plusDays(5).atTime(14, 0);
        int showId = scheduleShow(start);

        // 1. Customer acquires an active multi-seat hold through Module 4
        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(1)
                .showId(showId)
                .seatNumbers(List.of("1A", "1B"))
                .build());
        long bookingsBefore = bookingOrderRepository.count();

        // 2. Cinema staff cancels the show through real Module 2 endpoint while the hold is active
        mockMvc.perform(post("/api/v1/module2/shows/" + showId + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                ShowCancelRequest.builder().reason("HVAC outage in hall")
                                        .requestedByUserId(staffUserId).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changeType").value("CANCELLED"));

        // 3. Customer attempts to confirm the active hold -> Module 4 re-checks M2.isSeatBlocked and returns 409 SEAT_BLOCKED
        CheckoutRequest checkoutReq = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(checkoutReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SEAT_BLOCKED"));

        // 4. Confirm no booking order was persisted and neither seat 1A nor 1B was marked booked
        assertThat(bookingOrderRepository.count()).isEqualTo(bookingsBefore);
        List<ShowSeat> showSeats = showSeatRepository.findByShowIdOrderBySeatNoAsc(showId);
        for (String seatNo : List.of("1A", "1B")) {
            ShowSeat seat = showSeats.stream().filter(s -> s.getSeatNo().equals(seatNo)).findFirst().orElseThrow();
            assertThat(seat.isAvailable()).isTrue();
        }
    }

    @Test
    void m2RescheduleUpdatesModule4BookingShowDateTimeAndRecalculatesRefundTierInBothDirections() throws Exception {
        LocalDateTime now = LocalDateTime.now(clock);
        // Guaranteed 3h..19h ahead AND within M2 opening hours (09:00..23:00) at any time of day -> always 50% tier (2-24h)
        LocalDateTime midTierSlot = now.getHour() < 15
                ? now.toLocalDate().atTime(18, 0)
                : now.toLocalDate().plusDays(1).atTime(10, 0);
        // Guaranteed >= 72h ahead AND within opening hours -> always 80% tier (>=24h)
        LocalDateTime highTierSlot = now.toLocalDate().plusDays(3).atTime(14, 0);

        // --- Direction 1: Move show inward from >=24h (80%) to 2-24h (50%) ---
        int showA = scheduleShow(highTierSlot);
        CheckoutResponse bookingA = holdAndCheckout(1, showA, "1A");
        assertThat(bookingA.getShowDateTime()).isEqualTo(highTierSlot);

        mockMvc.perform(post("/api/v1/module2/shows/" + showA + "/reschedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ShowRescheduleRequest.builder()
                                .requestedByUserId(staffUserId)
                                .newStartTime(midTierSlot)
                                .reason("Moved earlier to afternoon/morning slot")
                                .build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changeType").value("RESCHEDULED"));

        // GET /bookings/{ref} and listBookings() immediately reflect the live rescheduled Show start time
        mockMvc.perform(get("/api/v1/module4/bookings/" + bookingA.getBookingReference()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.showDateTime").value(midTierSlot.toString() + ":00"));
        assertThat(bookingService.listBookings())
                .anySatisfy(b -> {
                    assertThat(b.getBookingReference()).isEqualTo(bookingA.getBookingReference());
                    assertThat(b.getShowDateTime()).isEqualTo(midTierSlot);
                });

        // Customer cancellation recalculates refund against the live rescheduled time -> 50% (RM 9.00 of RM 18.00)
        mockMvc.perform(post("/api/v1/module4/bookings/" + bookingA.getBookingReference() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelBookingRequest("Cannot attend new time"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundPercent").value(50))
                .andExpect(jsonPath("$.refundAmount").value(9.00));

        // --- Direction 2: Move show outward from 2-24h (50%) to >=24h (80%) ---
        LocalDateTime midTierSlotB = midTierSlot.plusHours(3); // Still within 09:00-23:00 (21:00 or 13:00) and non-clashing
        LocalDateTime highTierSlotB = now.toLocalDate().plusDays(4).atTime(14, 0);
        int showB = scheduleShow(midTierSlotB);
        CheckoutResponse bookingB = holdAndCheckout(2, showB, "2A");
        assertThat(bookingB.getShowDateTime()).isEqualTo(midTierSlotB);

        mockMvc.perform(post("/api/v1/module2/shows/" + showB + "/reschedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ShowRescheduleRequest.builder()
                                .requestedByUserId(staffUserId)
                                .newStartTime(highTierSlotB)
                                .reason("Postponed for maintenance")
                                .build())))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/module4/bookings/" + bookingB.getBookingReference()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.showDateTime").value(highTierSlotB.toString() + ":00"));

        // Customer cancellation now receives 80% refund (RM 22.40 of RM 28.00) instead of stale 50%
        mockMvc.perform(post("/api/v1/module4/bookings/" + bookingB.getBookingReference() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelBookingRequest("Postponed date conflict"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundPercent").value(80))
                .andExpect(jsonPath("$.refundAmount").value(22.40));

        // Subsequent reschedule of showB does NOT retroactively alter the already-cancelled booking's audit showDateTime
        LocalDateTime laterSlotB = now.toLocalDate().plusDays(6).atTime(16, 0);
        mockMvc.perform(post("/api/v1/module2/shows/" + showB + "/reschedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ShowRescheduleRequest.builder()
                                .requestedByUserId(staffUserId)
                                .newStartTime(laterSlotB)
                                .reason("Second schedule adjustment")
                                .build())))
                .andExpect(status().isOk());
        CheckoutResponse cancelledSnapshot = bookingService.getBooking(bookingB.getBookingReference());
        assertThat(cancelledSnapshot.getShowDateTime()).isEqualTo(highTierSlotB);
        assertThat(cancelledSnapshot.getRefundAmount()).isEqualByComparingTo(new BigDecimal("22.40"));
    }

    private int scheduleShow(LocalDateTime startTime) {
        return hallOperationsService.scheduleShow(ScheduleShowRequest.builder()
                .theaterId(hall.getId())
                .movieId(movie.getId())
                .startTime(startTime)
                .classicPrice(18)
                .premiumPrice(28)
                .requestedByUserId(staffUserId)
                .build()).getShowId();
    }

    private CheckoutResponse holdAndCheckout(int userId, int showId, String seatNo) {
        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId)
                .showId(showId)
                .seatNumbers(List.of(seatNo))
                .build());
        return bookingService.checkout(CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build());
    }

    private void addSeat(Theater theater, String seatNo, SeatType type) {
        TheaterSeat seat = new TheaterSeat();
        seat.setSeatNo(seatNo);
        seat.setSeatType(type);
        seat.setTheater(theater);
        theater.getTheaterSeatList().add(seat);
    }
}
