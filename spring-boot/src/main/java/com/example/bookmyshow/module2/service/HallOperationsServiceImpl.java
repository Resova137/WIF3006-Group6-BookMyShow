package com.example.bookmyshow.module2.service;

import com.example.bookmyshow.Enums.SeatType;
import com.example.bookmyshow.Models.Movie;
import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Models.Theater;
import com.example.bookmyshow.Models.TheaterSeat;
import com.example.bookmyshow.Repository.MovieRepository;
import com.example.bookmyshow.Repository.TheaterRepository;
import com.example.bookmyshow.module2.api.HallOperationsService;
import com.example.bookmyshow.module2.config.HallOperationsProperties;
import com.example.bookmyshow.module2.dto.ScheduleCheckResponse;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.exception.HallOperationsException;
import com.example.bookmyshow.module2.repository.HallShowRepository;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Module 2: Hall Operations, Smart Scheduling and Dynamic Pricing.
 * Owner: Elysia Yung Shi Xi (23004935).
 *
 * Implemented so far:
 *  - M2.1 Showtime conflict and cleaning-buffer validation per hall.
 * Still to come: M2.2 seat blocking, M2.3 dynamic pricing, M2.4 cancel/reschedule, M2.5 occupancy.
 */
@Service
public class HallOperationsServiceImpl implements HallOperationsService {

    private static final Logger log = LoggerFactory.getLogger(HallOperationsServiceImpl.class);

    private final HallShowRepository hallShowRepository;
    private final TheaterRepository theaterRepository;
    private final MovieRepository movieRepository;
    private final HallOperationsProperties properties;
    private final Clock clock;
    /** Optional link to Module 5 for staff role checks (null while Module 5 is not built). */
    private final ObjectProvider<AuthLoyaltyService> authLoyaltyProvider;

    public HallOperationsServiceImpl(HallShowRepository hallShowRepository,
                                     TheaterRepository theaterRepository,
                                     MovieRepository movieRepository,
                                     HallOperationsProperties properties,
                                     Clock clock,
                                     ObjectProvider<AuthLoyaltyService> authLoyaltyProvider) {
        this.hallShowRepository = hallShowRepository;
        this.theaterRepository = theaterRepository;
        this.movieRepository = movieRepository;
        this.properties = properties;
        this.clock = clock;
        this.authLoyaltyProvider = authLoyaltyProvider;
    }

    // =====================================================================
    // M2.1 Showtime conflict and cleaning-buffer validation
    // =====================================================================

    /**
     * Interface method used by other modules: does a new show clash with any show already in this hall?
     * A show keeps the hall busy from its start until its end plus the cleaning gap.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean hasSchedulingConflict(int theaterId, LocalDateTime startTime, int durationMinutes, int bufferMinutes) {
        if (!theaterRepository.existsById(theaterId)) {
            throw HallOperationsException.notFound("THEATER_NOT_FOUND", "Theater (hall) " + theaterId + " does not exist.");
        }
        validateDurationAndBuffer(durationMinutes, bufferMinutes);
        return findConflict(theaterId, startTime, durationMinutes, bufferMinutes, null).isPresent();
    }

    /** M2.1 Check a proposed showtime without saving anything (used by the "check" endpoint). */
    @Transactional(readOnly = true)
    public ScheduleCheckResponse checkSchedule(ScheduleShowRequest request) {
        Theater theater = getTheater(request.getTheaterId());
        Movie movie = getMovie(request.getMovieId());
        validateStartTime(request.getStartTime());
        return evaluate(theater, movie, request.getStartTime(), resolveBuffer(request.getBufferMinutes()),
                request.getExcludeShowId());
    }

    /**
     * M2.1 Schedule a new show: validate the request, reject clashes (HTTP 409),
     * then create the show and one ShowSeat per hall seat at the given base prices.
     */
    @Transactional
    public ScheduledShowResponse scheduleShow(ScheduleShowRequest request) {
        requireStaff(request.getRequestedByUserId());

        Theater theater = getTheater(request.getTheaterId());
        Movie movie = getMovie(request.getMovieId());
        validateStartTime(request.getStartTime());
        validatePrices(request.getClassicPrice(), request.getPremiumPrice());

        List<TheaterSeat> hallSeats = theater.getTheaterSeatList();
        if (hallSeats == null || hallSeats.isEmpty()) {
            throw HallOperationsException.badRequest("NO_SEATS",
                    "Theater " + theater.getId() + " has no seats yet. Add seats before scheduling shows.");
        }

        int buffer = resolveBuffer(request.getBufferMinutes());
        ScheduleCheckResponse check = evaluate(theater, movie, request.getStartTime(), buffer, null);
        if (check.isConflict()) {
            throw HallOperationsException.conflict("SCHEDULING_CONFLICT", check.getMessage());
        }

        LocalDateTime start = request.getStartTime().withSecond(0).withNano(0);
        Show show = Show.builder()
                .movie(movie)
                .theater(theater)
                .date(toDate(start.toLocalDate()))
                .time(start.toLocalTime())
                .showSeatList(new ArrayList<>())
                .ticketList(new ArrayList<>())
                .build();

        // Same seat generation as the original associateShowSeats, done in the same step
        for (TheaterSeat hallSeat : hallSeats) {
            ShowSeat showSeat = new ShowSeat();
            showSeat.setSeatNo(hallSeat.getSeatNo());
            showSeat.setSeatType(hallSeat.getSeatType());
            showSeat.setPrice(hallSeat.getSeatType() == SeatType.PREMIUM
                    ? request.getPremiumPrice()
                    : request.getClassicPrice());
            showSeat.setAvailable(true);
            showSeat.setFoodAttached(false);
            showSeat.setShow(show);
            show.getShowSeatList().add(showSeat);
        }
        show = hallShowRepository.save(show);

        log.info("[Module 2] Scheduled show {} ({}) in theater {} at {} with {} seats.",
                show.getId(), movie.getMovieName(), theater.getId(), start, hallSeats.size());

        ScheduledShowResponse response = toResponse(show, buffer);
        response.setMessage("Show scheduled. The hall is free again at " + response.getHallFreeAt() + ".");
        return response;
    }

    /** M2.1 List one hall's shows on a date, with end times and cleaning gaps (for the demo page). */
    @Transactional(readOnly = true)
    public List<ScheduledShowResponse> getHallSchedule(int theaterId, LocalDate date) {
        getTheater(theaterId);
        int buffer = properties.getDefaultBufferMinutes();
        return hallShowRepository.findByTheater_Id(theaterId).stream()
                .filter(this::hasStartTime)
                .filter(s -> startOf(s).toLocalDate().equals(date))
                .sorted(Comparator.comparing(this::startOf))
                .map(s -> toResponse(s, buffer))
                .toList();
    }

    // =====================================================================
    // Not built yet (safe placeholders so Module 4 keeps working)
    // =====================================================================

    @Override
    public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked) {
        throw new UnsupportedOperationException("M2.2 seat blocking is not implemented yet.");
    }

    /** Module 4 calls this on every seat hold, so it must not throw: no seat is blocked until M2.2 is built. */
    @Override
    public boolean isSeatBlocked(int showId, String seatNo) {
        return false;
    }

    /** Module 4 catches this and falls back to the seat's normal price until M2.3 is built. */
    @Override
    public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
        throw new UnsupportedOperationException("M2.3 dynamic pricing is not implemented yet.");
    }

    @Override
    public List<String> detectAffectedBookings(int showId) {
        throw new UnsupportedOperationException("M2.4 affected-booking detection is not implemented yet.");
    }

    @Override
    public double calculateHallOccupancyRate(int showId) {
        throw new UnsupportedOperationException("M2.5 occupancy calculation is not implemented yet.");
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    /** Builds the clash-check result for a proposed show. */
    private ScheduleCheckResponse evaluate(Theater theater, Movie movie, LocalDateTime start,
                                           int buffer, Integer excludeShowId) {
        int duration = durationOf(movie);
        validateDurationAndBuffer(duration, buffer);

        LocalDateTime end = start.plusMinutes(duration);
        ScheduleCheckResponse.ScheduleCheckResponseBuilder result = ScheduleCheckResponse.builder()
                .theaterId(theater.getId())
                .theaterName(theater.getName())
                .movieName(movie.getMovieName())
                .requestedStart(start)
                .requestedEnd(end)
                .hallFreeAt(end.plusMinutes(buffer))
                .durationMinutes(duration)
                .bufferMinutes(buffer);

        Optional<Show> clash = findConflict(theater.getId(), start, duration, buffer, excludeShowId);
        if (clash.isEmpty()) {
            return result.conflict(false)
                    .message("No clash. The hall is free from " + start + " until " + end.plusMinutes(buffer)
                            + " (including a " + buffer + "-minute cleaning gap).")
                    .build();
        }

        Show other = clash.get();
        LocalDateTime otherStart = startOf(other);
        LocalDateTime otherEnd = otherStart.plusMinutes(durationOf(other.getMovie()));
        return result.conflict(true)
                .conflictingShowId(other.getId())
                .conflictingMovieName(other.getMovie().getMovieName())
                .conflictingStart(otherStart)
                .conflictingEnd(otherEnd)
                .message("Clashes with show " + other.getId() + " (" + other.getMovie().getMovieName() + ", "
                        + otherStart + " to " + otherEnd + ", plus a " + buffer
                        + "-minute cleaning gap) in theater " + theater.getId() + ".")
                .build();
    }

    /**
     * Finds the earliest show in the hall that overlaps the new one.
     * Two shows overlap when each starts before the other's end-plus-cleaning-gap.
     */
    private Optional<Show> findConflict(int theaterId, LocalDateTime start, int duration, int buffer,
                                        Integer excludeShowId) {
        LocalDateTime newBusyUntil = start.plusMinutes((long) duration + buffer);
        return hallShowRepository.findByTheater_Id(theaterId).stream()
                .filter(s -> excludeShowId == null || s.getId() != excludeShowId)
                .filter(this::hasStartTime)
                .filter(this::isActive)
                .filter(s -> {
                    LocalDateTime existingStart = startOf(s);
                    LocalDateTime existingBusyUntil = existingStart.plusMinutes((long) durationOf(s.getMovie()) + buffer);
                    return start.isBefore(existingBusyUntil) && existingStart.isBefore(newBusyUntil);
                })
                .min(Comparator.comparing(this::startOf));
    }

    /** Placeholder: every show counts as active until M2.4 adds cancelled shows. */
    private boolean isActive(Show show) {
        return true;
    }

    /** Module 5 role check: only cinema staff or admins may schedule shows (skipped if Module 5 is missing). */
    private void requireStaff(Integer userId) {
        AuthLoyaltyService m5 = authLoyaltyProvider.getIfAvailable();
        if (m5 == null) {
            log.info("[Module 2] Module 5 unavailable; staff role not checked (userId={}).", userId);
            return;
        }
        if (userId == null) {
            throw HallOperationsException.forbidden("STAFF_ID_REQUIRED",
                    "requestedByUserId is required so the staff role can be checked.");
        }
        if (!m5.hasRole(userId, "CINEMA_STAFF") && !m5.hasRole(userId, "ADMIN")) {
            throw HallOperationsException.forbidden("ACCESS_DENIED",
                    "User " + userId + " is not cinema staff or an administrator.");
        }
    }

    private void validateStartTime(LocalDateTime start) {
        if (start == null) {
            throw HallOperationsException.badRequest("INVALID_REQUEST", "startTime is required.");
        }
        if (!start.isAfter(LocalDateTime.now(clock))) {
            throw HallOperationsException.badRequest("START_IN_PAST", "Shows can only be scheduled in the future.");
        }
        LocalTime time = start.toLocalTime();
        if (time.isBefore(properties.getOpeningTime()) || time.isAfter(properties.getLastShowStart())) {
            throw HallOperationsException.badRequest("OUTSIDE_OPERATING_HOURS",
                    "Shows must start between " + properties.getOpeningTime() + " and "
                            + properties.getLastShowStart() + ".");
        }
    }

    private void validateDurationAndBuffer(int durationMinutes, int bufferMinutes) {
        if (durationMinutes <= 0) {
            throw HallOperationsException.badRequest("INVALID_DURATION", "Movie duration must be more than 0 minutes.");
        }
        if (bufferMinutes < 0 || bufferMinutes > properties.getMaxBufferMinutes()) {
            throw HallOperationsException.badRequest("INVALID_BUFFER",
                    "Cleaning gap must be between 0 and " + properties.getMaxBufferMinutes() + " minutes.");
        }
    }

    private void validatePrices(Integer classicPrice, Integer premiumPrice) {
        if (classicPrice == null || premiumPrice == null || classicPrice <= 0 || premiumPrice <= 0) {
            throw HallOperationsException.badRequest("INVALID_PRICE",
                    "classicPrice and premiumPrice are required and must be more than 0.");
        }
        if (premiumPrice < classicPrice) {
            throw HallOperationsException.badRequest("INVALID_PRICE",
                    "premiumPrice cannot be lower than classicPrice.");
        }
    }

    private int resolveBuffer(Integer requested) {
        return requested != null ? requested : properties.getDefaultBufferMinutes();
    }

    private Theater getTheater(Integer theaterId) {
        return theaterRepository.findById(theaterId)
                .orElseThrow(() -> HallOperationsException.notFound("THEATER_NOT_FOUND",
                        "Theater (hall) " + theaterId + " does not exist."));
    }

    private Movie getMovie(Integer movieId) {
        return movieRepository.findById(movieId)
                .orElseThrow(() -> HallOperationsException.notFound("MOVIE_NOT_FOUND",
                        "Movie " + movieId + " does not exist."));
    }

    /** Movie length rounded up to whole minutes (the original Movie stores it as a double). */
    private int durationOf(Movie movie) {
        return movie == null ? 0 : (int) Math.ceil(movie.getDuration());
    }

    private boolean hasStartTime(Show show) {
        return show.getDate() != null && show.getTime() != null;
    }

    /** The original Show stores the date and the time separately; this joins them. */
    private LocalDateTime startOf(Show show) {
        LocalDate date = Instant.ofEpochMilli(show.getDate().getTime()).atZone(clock.getZone()).toLocalDate();
        return LocalDateTime.of(date, show.getTime());
    }

    /** Stored the same way as the original DataInitializer: midnight of that day. */
    private Date toDate(LocalDate date) {
        return Date.from(date.atStartOfDay(clock.getZone()).toInstant());
    }

    private ScheduledShowResponse toResponse(Show show, int buffer) {
        LocalDateTime start = startOf(show);
        int duration = durationOf(show.getMovie());
        LocalDateTime end = start.plusMinutes(duration);
        return ScheduledShowResponse.builder()
                .showId(show.getId())
                .theaterId(show.getTheater().getId())
                .theaterName(show.getTheater().getName())
                .movieId(show.getMovie().getId())
                .movieName(show.getMovie().getMovieName())
                .startTime(start)
                .endTime(end)
                .hallFreeAt(end.plusMinutes(buffer))
                .durationMinutes(duration)
                .bufferMinutes(buffer)
                .seatCount(show.getShowSeatList() == null ? 0 : show.getShowSeatList().size())
                .build();
    }
}
