package com.example.bookmyshow.module2.bootstrap;

import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * Module 2 demo data (Elysia Yung Shi Xi, 23004935), loaded once after start-up.
 *
 * Adds a second hall so the demo can show that the same time in a different hall is not a clash,
 * and three shows that show off the pricing rules:
 *  - a weekday 15:00 show (base price),
 *  - a Saturday 13:00 show (weekend +20%),
 *  - a Saturday 20:00 show (weekend +20%, peak +15%) with one maintenance seat and one VIP seat blocked.
 * Reuses the movies Module 4 already seeded (no new movies, so Module 1's movie counts are unchanged).
 * Skips everything if Hall 2 already exists, so restarting the app or running tests does not duplicate it.
 */
@Component
public class Module2DataInitializer {

    private static final Logger log = LoggerFactory.getLogger(Module2DataInitializer.class);

    static final String HALL_2_LOCATION = "Group 6 Cineplex - Hall 2";

    private final TheaterRepository theaterRepository;
    private final MovieRepository movieRepository;
    private final HallOperationsServiceImpl hallOperationsService;
    private final Clock clock;

    public Module2DataInitializer(TheaterRepository theaterRepository,
                                  MovieRepository movieRepository,
                                  HallOperationsServiceImpl hallOperationsService,
                                  Clock clock) {
        this.theaterRepository = theaterRepository;
        this.movieRepository = movieRepository;
        this.hallOperationsService = hallOperationsService;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        try {
            boolean exists = theaterRepository.findAll().stream()
                    .anyMatch(t -> HALL_2_LOCATION.equals(t.getLocation()));
            if (exists) {
                log.info("[Module 2] Demo data already present; skipping.");
                return;
            }
            Movie dune = movieRepository.findByMovieName("Dune: Part Two");
            Movie interstellar = movieRepository.findByMovieName("Interstellar IMAX");
            if (dune == null || interstellar == null) {
                log.warn("[Module 2] Module 4 starter movies not found; Module 2 demo data not loaded.");
                return;
            }

            Theater hall2 = theaterRepository.save(buildHall2());

            LocalDate today = LocalDate.now(clock);
            LocalDate weekday = today.plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY));
            LocalDate saturday = today.plusDays(3).with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));

            schedule(hall2, interstellar, weekday.atTime(15, 0));
            schedule(hall2, interstellar, saturday.atTime(13, 0));
            int eveningShow = schedule(hall2, dune, saturday.atTime(20, 0));

            hallOperationsService.changeSeatBlocksAsSystem(eveningShow, SeatBlockRequest.builder()
                    .seatNos(List.of("1A")).reason("MAINTENANCE").note("Broken recliner").blocked(true).build());
            hallOperationsService.changeSeatBlocksAsSystem(eveningShow, SeatBlockRequest.builder()
                    .seatNos(List.of("3F")).reason("VIP").note("Reserved for guest of honour").blocked(true).build());

            log.info("[Module 2] Seeded demo data: Hall 2 (18 seats) with 3 shows; seats 1A (maintenance) and 3F (VIP) "
                    + "blocked on show {}.", eveningShow);
        } catch (RuntimeException ex) {
            // Demo data must never stop the application from starting
            log.warn("[Module 2] Demo data not loaded: {}", ex.getMessage());
        }
    }

    private int schedule(Theater hall, Movie movie, LocalDateTime start) {
        return hallOperationsService.scheduleShowAsSystem(ScheduleShowRequest.builder()
                .theaterId(hall.getId())
                .movieId(movie.getId())
                .startTime(start)
                .classicPrice(18)
                .premiumPrice(28)
                .build()).getShowId();
    }

    /** Rows 1-2 classic, row 3 premium, seats A-F. */
    private Theater buildHall2() {
        Theater hall = Theater.builder()
                .name("Hall 2 (Recliner)")
                .location(HALL_2_LOCATION)
                .theaterSeatList(new ArrayList<>())
                .showList(new ArrayList<>())
                .build();
        for (int row = 1; row <= 3; row++) {
            for (char col = 'A'; col <= 'F'; col++) {
                TheaterSeat seat = new TheaterSeat();
                seat.setSeatNo(row + String.valueOf(col));
                seat.setSeatType(row == 3 ? SeatType.PREMIUM : SeatType.CLASSIC);
                seat.setTheater(hall);
                hall.getTheaterSeatList().add(seat);
            }
        }
        return hall;
    }
}
