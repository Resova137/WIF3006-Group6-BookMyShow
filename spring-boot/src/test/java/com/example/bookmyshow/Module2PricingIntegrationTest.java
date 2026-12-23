package com.example.bookmyshow;

import com.example.bookmyshow.Enums.Genre;
import com.example.bookmyshow.Enums.Language;
import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.config.HallOperationsProperties;
import com.example.bookmyshow.module2.dto.PriceQuoteResponse;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 2 (Elysia Yung Shi Xi, 23004935) — M2.3 Dynamic ticket pricing engine.
 *
 * Two shows in a test hall (base prices: classic RM18, premium RM28):
 *  - weekdayShow: a Wednesday at 14:00 (no weekend, no peak)
 *  - weekendPeakShow: a Saturday at 20:00 (weekend +20%, peak +15%)
 * Booking times are passed in explicitly, so the results never depend on today's date.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module2PricingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private HallOperationsServiceImpl hallOperationsService;

    @Autowired
    private HallOperationsProperties properties;

    @Autowired
    private TheaterRepository theaterRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private AuthService authService;

    private int staffUserId;
    private int weekdayShow;
    private LocalDateTime weekdayStart;
    private int weekendPeakShow;
    private LocalDateTime weekendPeakStart;

    @BeforeEach
    void setUp() {
        Theater hall = Theater.builder()
                .name("M2 Pricing Hall")
                .location("M2-PRICE-" + UUID.randomUUID())
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        addSeat(hall, "1A", SeatType.CLASSIC);
        addSeat(hall, "2A", SeatType.PREMIUM);
        addSeat(hall, "2B", SeatType.PREMIUM);
        hall = theaterRepository.save(hall);

        Movie movie = movieRepository.save(Movie.builder()
                .movieName("M2 Pricing Movie")
                .duration(120)
                .rating(8.0)
                .releaseDate(new Date())
                .genre(Genre.SCIFICTION)
                .language(Language.ENGLISH)
                .showList(new ArrayList<>())
                .build());

        // Module 5 checks the staff role on Module 2 changes, so use a real CINEMA_STAFF account (rolled back).
        staffUserId = authService.createAccount("M2 Pricing Staff",
                "m2-pricing-staff-" + UUID.randomUUID() + "@module2.test", "StaffPass123",
                30, null, Role.CINEMA_STAFF).getUserId();

        LocalDate base = LocalDate.now(clock).plusDays(10);
        weekdayStart = base.with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY)).atTime(14, 0);
        weekendPeakStart = base.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)).atTime(20, 0);
        weekdayShow = schedule(hall, movie, weekdayStart);
        weekendPeakShow = schedule(hall, movie, weekendPeakStart);
    }

    @Test
    void tcM203a_weekdayAfternoonBookedLateCostsBasePrice() {
        PriceQuoteResponse classic = quote(weekdayShow, "1A", weekdayStart.minusDays(1));
        PriceQuoteResponse premium = quote(weekdayShow, "2A", weekdayStart.minusDays(1));
        assertThat(classic.getFinalPrice()).isEqualByComparingTo("18.00");
        assertThat(premium.getFinalPrice()).isEqualByComparingTo("28.00");
        assertThat(premium.getAppliedRules()).isEmpty();
    }

    @Test
    void tcM203b_weekendPeakShowAddsBothSurcharges() {
        // Premium: 28 x 1.20 x 1.15 = 38.64 -> RM 38.50; classic: 18 x 1.20 x 1.15 = 24.84 -> RM 25.00
        PriceQuoteResponse premium = quote(weekendPeakShow, "2A", weekendPeakStart.minusHours(2));
        PriceQuoteResponse classic = quote(weekendPeakShow, "1A", weekendPeakStart.minusHours(2));
        assertThat(premium.getFinalPrice()).isEqualByComparingTo("38.50");
        assertThat(classic.getFinalPrice()).isEqualByComparingTo("25.00");
        assertThat(premium.getAppliedRules()).hasSize(2);
    }

    @Test
    void tcM203c_earlyBirdDiscount() {
        // Weekday, booked 5 days ahead: premium 28 x 0.90 = 25.20 -> RM 25.00; classic 18 x 0.90 = 16.20 -> RM 16.00
        assertThat(quote(weekdayShow, "2A", weekdayStart.minusDays(5)).getFinalPrice()).isEqualByComparingTo("25.00");
        assertThat(quote(weekdayShow, "1A", weekdayStart.minusDays(5)).getFinalPrice()).isEqualByComparingTo("16.00");
        // Exactly 3 days ahead still counts; 2 days does not
        assertThat(quote(weekdayShow, "2A", weekdayStart.minusDays(3)).getFinalPrice()).isEqualByComparingTo("25.00");
        assertThat(quote(weekdayShow, "2A", weekdayStart.minusDays(2)).getFinalPrice()).isEqualByComparingTo("28.00");
        // All three rules together: 28 x 1.20 x 1.15 x 0.90 = 34.776 -> RM 35.00
        PriceQuoteResponse all = quote(weekendPeakShow, "2A", weekendPeakStart.minusDays(5));
        assertThat(all.getFinalPrice()).isEqualByComparingTo("35.00");
        assertThat(all.getAppliedRules()).hasSize(3);
    }

    @Test
    void tcM203d_priceStaysWithinMinimumAndMaximumLimits() {
        int originalWeekend = properties.getWeekendSurchargePercent();
        int originalEarlyBird = properties.getEarlyBirdDiscountPercent();
        try {
            // Weekend +100%: 28 x 2.00 x 1.15 = 64.40, capped at 150% of RM 28 = RM 42.00
            properties.setWeekendSurchargePercent(100);
            PriceQuoteResponse capped = quote(weekendPeakShow, "2A", weekendPeakStart.minusHours(2));
            assertThat(capped.getFinalPrice()).isEqualByComparingTo("42.00");
            assertThat(capped.isLimitApplied()).isTrue();

            // Early bird -50%: 28 x 0.50 = 14.00, raised to 70% of RM 28 = 19.60, rounded up to RM 20.00
            properties.setEarlyBirdDiscountPercent(50);
            PriceQuoteResponse floored = quote(weekdayShow, "2A", weekdayStart.minusDays(5));
            assertThat(floored.getFinalPrice()).isEqualByComparingTo("20.00");
            assertThat(floored.isLimitApplied()).isTrue();
        } finally {
            properties.setWeekendSurchargePercent(originalWeekend);
            properties.setEarlyBirdDiscountPercent(originalEarlyBird);
        }
    }

    @Test
    void tcM203e_switchingDynamicPricingOffUsesBasePrice() {
        properties.setDynamicPricingEnabled(false);
        try {
            assertThat(quote(weekendPeakShow, "2A", weekendPeakStart.minusHours(2)).getFinalPrice())
                    .isEqualByComparingTo("28.00");
        } finally {
            properties.setDynamicPricingEnabled(true);
        }
    }

    @Test
    void tcM203f_quoteEndpointAndErrors() throws Exception {
        mockMvc.perform(get("/api/v1/module2/pricing/quote")
                        .param("showId", String.valueOf(weekendPeakShow))
                        .param("seatNo", "2A")
                        .param("bookingTime", weekendPeakStart.minusHours(2).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.basePrice").value(28.0))
                .andExpect(jsonPath("$.finalPrice").value(38.5));

        mockMvc.perform(get("/api/v1/module2/pricing/quote")
                        .param("showId", String.valueOf(weekdayShow))
                        .param("seatNo", "9Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_SEAT_NO"));

        mockMvc.perform(get("/api/v1/module2/pricing/quote")
                        .param("showId", String.valueOf(weekdayShow))
                        .param("seatNo", "1A")
                        .param("bookingTime", weekdayStart.plusMinutes(5).toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SHOW_STARTED"));

        mockMvc.perform(get("/api/v1/module2/pricing/quote")
                        .param("showId", "999999")
                        .param("seatNo", "1A"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHOW_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/module2/pricing/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weekendSurchargePercent").value(20));
    }

    @Test
    void tcM203g_seatMapShowsLivePriceOnlyForAvailableSeats() throws Exception {
        hallOperationsService.changeSeatBlocks(weekdayShow, SeatBlockRequest.builder()
                .seatNos(List.of("2B")).reason("VIP").blocked(true).requestedByUserId(staffUserId).build());

        mockMvc.perform(get("/api/v1/module2/shows/" + weekdayShow + "/seat-map"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[1].seats[0].seatNo").value("2A"))
                .andExpect(jsonPath("$.rows[1].seats[0].currentPrice").isNumber())
                .andExpect(jsonPath("$.rows[1].seats[1].seatNo").value("2B"))
                .andExpect(jsonPath("$.rows[1].seats[1].currentPrice").doesNotExist());
    }

    // ----- helpers -----

    private PriceQuoteResponse quote(int showId, String seatNo, LocalDateTime bookingTime) {
        return hallOperationsService.getPriceQuote(showId, seatNo, bookingTime);
    }

    private int schedule(Theater hall, Movie movie, LocalDateTime start) {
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
