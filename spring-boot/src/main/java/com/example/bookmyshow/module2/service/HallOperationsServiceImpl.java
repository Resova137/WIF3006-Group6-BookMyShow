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
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.dto.SeatBlockResponse;
import com.example.bookmyshow.module2.dto.SeatMapResponse;
import com.example.bookmyshow.module2.enums.BlockReason;
import com.example.bookmyshow.module2.enums.SeatState;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.exception.HallOperationsException;
import com.example.bookmyshow.module2.model.SeatBlock;
import com.example.bookmyshow.module2.repository.HallShowRepository;
import com.example.bookmyshow.module2.repository.SeatBlockRepository;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.repository.SeatHoldRepository;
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
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Module 2: Hall Operations, Smart Scheduling and Dynamic Pricing.
 * Owner: Elysia Yung Shi Xi (23004935).
 *
 * Implemented so far:
 *  - M2.1 Showtime conflict and cleaning-buffer validation per hall.
 *  - M2.2 Interactive seat map with maintenance or VIP seat blocking.
 * Still to come: M2.3 dynamic pricing, M2.4 cancel/reschedule, M2.5 occupancy.
 */
@Service
public class HallOperationsServiceImpl implements HallOperationsService {

    private static final Logger log = LoggerFactory.getLogger(HallOperationsServiceImpl.class);

    private final HallShowRepository hallShowRepository;
    private final SeatBlockRepository seatBlockRepository;
    /** Module 4's seat holds, read only (to show HELD seats and refuse blocking them). */
    private final SeatHoldRepository seatHoldRepository;
    private final TheaterRepository theaterRepository;
    private final MovieRepository movieRepository;
    private final HallOperationsProperties properties;
    private final Clock clock;
    /** Optional link to Module 5 for staff role checks (null while Module 5 is not built). */
    private final ObjectProvider<AuthLoyaltyService> authLoyaltyProvider;

    public HallOperationsServiceImpl(HallShowRepository hallShowRepository,
                                     SeatBlockRepository seatBlockRepository,
                                     SeatHoldRepository seatHoldRepository,
                                     TheaterRepository theaterRepository,
                                     MovieRepository movieRepository,
                                     HallOperationsProperties properties,
                                     Clock clock,
                                     ObjectProvider<AuthLoyaltyService> authLoyaltyProvider) {
        this.hallShowRepository = hallShowRepository;
        this.seatBlockRepository = seatBlockRepository;
        this.seatHoldRepository = seatHoldRepository;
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
    // M2.2 Interactive seat map with maintenance or VIP seat blocking
    // =====================================================================

    /**
     * Interface method called by Module 4 before it holds a seat (Gap 7).
     * Must never throw for an ordinary seat: it only answers yes or no.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean isSeatBlocked(int showId, String seatNo) {
        if (seatNo == null || seatNo.isBlank()) {
            return false;
        }
        return seatBlockRepository.existsByShowIdAndSeatNoAndActiveTrue(showId, normaliseSeat(seatNo));
    }

    /** Interface method for other modules: same rules as the REST endpoint, answer as a map. */
    @Override
    @Transactional
    public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked) {
        SeatBlockResponse result = changeSeatBlocks(showId, SeatBlockRequest.builder()
                .seatNos(seatNos)
                .reason(blockReason)
                .blocked(blocked)
                .build());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("showId", result.getShowId());
        map.put("action", result.getAction());
        map.put("reason", result.getReason());
        map.put("seatNos", result.getSeatNos());
        map.put("totalBlockedSeats", result.getTotalBlockedSeats());
        map.put("message", result.getMessage());
        return map;
    }

    /**
     * M2.2 Block or unblock seats for one show. All-or-nothing: if any seat breaks a rule, nothing changes.
     * Blocking rules: valid reason, show not started, seat not booked, not held by a customer, not already blocked.
     * Unblocking rule: every seat must currently be blocked.
     */
    @Transactional
    public SeatBlockResponse changeSeatBlocks(int showId, SeatBlockRequest request) {
        requireStaff(request.getRequestedByUserId());
        Show show = getShow(showId);
        List<String> seats = normaliseSeats(request.getSeatNos());
        LocalDateTime now = LocalDateTime.now(clock);

        Map<String, ShowSeat> seatsByNo = show.getShowSeatList().stream()
                .collect(Collectors.toMap(ShowSeat::getSeatNo, Function.identity(), (a, b) -> a));
        List<String> missing = seats.stream().filter(s -> !seatsByNo.containsKey(s)).toList();
        if (!missing.isEmpty()) {
            throw HallOperationsException.badRequest("INVALID_SEAT_NO",
                    "Seat(s) " + String.join(", ", missing) + " do not exist for show " + showId + ".");
        }

        List<SeatBlock> activeBlocks = seatBlockRepository.findByShowIdAndActiveTrue(showId);
        Set<String> alreadyBlocked = activeBlocks.stream().map(SeatBlock::getSeatNo).collect(Collectors.toSet());

        if (request.isBlocked()) {
            BlockReason reason = parseReason(request.getReason());
            if (hasStartTime(show) && !startOf(show).isAfter(now)) {
                throw HallOperationsException.badRequest("SHOW_STARTED",
                        "Show " + showId + " has already started, so its seats can no longer be blocked.");
            }
            List<String> booked = seats.stream().filter(s -> !seatsByNo.get(s).isAvailable()).toList();
            if (!booked.isEmpty()) {
                throw HallOperationsException.conflict("SEAT_ALREADY_BOOKED",
                        "Seat(s) " + String.join(", ", booked) + " are already booked and cannot be blocked.");
            }
            Set<String> held = activelyHeldSeats(showId, now);
            List<String> heldRequested = seats.stream().filter(held::contains).toList();
            if (!heldRequested.isEmpty()) {
                throw HallOperationsException.conflict("SEAT_HELD",
                        "Seat(s) " + String.join(", ", heldRequested)
                                + " are being held by a customer in checkout. Try again after the hold ends.");
            }
            List<String> duplicates = seats.stream().filter(alreadyBlocked::contains).toList();
            if (!duplicates.isEmpty()) {
                throw HallOperationsException.conflict("ALREADY_BLOCKED",
                        "Seat(s) " + String.join(", ", duplicates) + " are already blocked.");
            }

            List<SeatBlock> newBlocks = seats.stream()
                    .map(seatNo -> SeatBlock.builder()
                            .showId(showId)
                            .seatNo(seatNo)
                            .reason(reason)
                            .note(request.getNote())
                            .active(true)
                            .blockedByUserId(request.getRequestedByUserId())
                            .blockedAt(now)
                            .build())
                    .toList();
            seatBlockRepository.saveAll(newBlocks);
            log.info("[Module 2] Blocked seats {} for show {} ({}).", seats, showId, reason);

            return SeatBlockResponse.builder()
                    .showId(showId)
                    .action("BLOCKED")
                    .reason(reason.name())
                    .seatNos(seats)
                    .totalBlockedSeats(alreadyBlocked.size() + seats.size())
                    .message("Blocked " + seats.size() + " seat(s) for " + reason.name()
                            + ". Customers can no longer hold or book them.")
                    .build();
        }

        List<String> notBlocked = seats.stream().filter(s -> !alreadyBlocked.contains(s)).toList();
        if (!notBlocked.isEmpty()) {
            throw HallOperationsException.conflict("NOT_BLOCKED",
                    "Seat(s) " + String.join(", ", notBlocked) + " are not blocked, so they cannot be unblocked.");
        }
        List<SeatBlock> toRelease = activeBlocks.stream().filter(b -> seats.contains(b.getSeatNo())).toList();
        for (SeatBlock block : toRelease) {
            block.setActive(false);
            block.setUnblockedAt(now);
            block.setUnblockedByUserId(request.getRequestedByUserId());
        }
        seatBlockRepository.saveAll(toRelease);
        log.info("[Module 2] Unblocked seats {} for show {}.", seats, showId);

        return SeatBlockResponse.builder()
                .showId(showId)
                .action("UNBLOCKED")
                .seatNos(seats)
                .totalBlockedSeats(alreadyBlocked.size() - seats.size())
                .message("Unblocked " + seats.size() + " seat(s). They are on sale again.")
                .build();
    }

    /** M2.2 Seat map: every seat with its state (BOOKED, BLOCKED, HELD or AVAILABLE), grouped by row. */
    @Transactional(readOnly = true)
    public SeatMapResponse getSeatMap(int showId) {
        Show show = getShow(showId);
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, SeatBlock> blocks = seatBlockRepository.findByShowIdAndActiveTrue(showId).stream()
                .collect(Collectors.toMap(SeatBlock::getSeatNo, Function.identity(), (a, b) -> a));
        Set<String> held = activelyHeldSeats(showId, now);

        List<SeatMapResponse.SeatCell> cells = show.getShowSeatList().stream()
                .sorted(Comparator.comparingInt((ShowSeat s) -> rowNumber(s.getSeatNo()))
                        .thenComparing(ShowSeat::getSeatNo))
                .map(seat -> {
                    SeatBlock block = blocks.get(seat.getSeatNo());
                    SeatState state;
                    if (!seat.isAvailable()) {
                        state = SeatState.BOOKED;
                    } else if (block != null) {
                        state = block.getReason() == BlockReason.VIP ? SeatState.BLOCKED_VIP : SeatState.BLOCKED_MAINTENANCE;
                    } else if (held.contains(seat.getSeatNo())) {
                        state = SeatState.HELD;
                    } else {
                        state = SeatState.AVAILABLE;
                    }
                    return SeatMapResponse.SeatCell.builder()
                            .seatNo(seat.getSeatNo())
                            .seatType(seat.getSeatType() == null ? null : seat.getSeatType().name())
                            .basePrice(seat.getPrice())
                            .state(state)
                            .blockNote(block == null ? null : block.getNote())
                            .build();
                })
                .toList();

        Map<String, List<SeatMapResponse.SeatCell>> byRow = new LinkedHashMap<>();
        for (SeatMapResponse.SeatCell cell : cells) {
            byRow.computeIfAbsent(rowLabel(cell.getSeatNo()), k -> new ArrayList<>()).add(cell);
        }
        List<SeatMapResponse.SeatRow> rows = byRow.entrySet().stream()
                .map(e -> SeatMapResponse.SeatRow.builder().row(e.getKey()).seats(e.getValue()).build())
                .toList();

        return SeatMapResponse.builder()
                .showId(show.getId())
                .movieName(show.getMovie() == null ? null : show.getMovie().getMovieName())
                .theaterName(show.getTheater() == null ? null : show.getTheater().getName())
                .startTime(hasStartTime(show) ? startOf(show) : null)
                .totalSeats(cells.size())
                .availableSeats(countState(cells, SeatState.AVAILABLE))
                .heldSeats(countState(cells, SeatState.HELD))
                .bookedSeats(countState(cells, SeatState.BOOKED))
                .blockedSeats(countState(cells, SeatState.BLOCKED_MAINTENANCE) + countState(cells, SeatState.BLOCKED_VIP))
                .rows(rows)
                .build();
    }

    /** M2.2 Full block and unblock history for a show (audit trail), newest first. */
    @Transactional(readOnly = true)
    public List<SeatBlock> getSeatBlockHistory(int showId) {
        getShow(showId);
        return seatBlockRepository.findByShowIdOrderByBlockedAtDesc(showId);
    }

    // =====================================================================
    // Not built yet (safe placeholders so Module 4 keeps working)
    // =====================================================================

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

    private Show getShow(int showId) {
        return hallShowRepository.findById(showId)
                .orElseThrow(() -> HallOperationsException.notFound("SHOW_NOT_FOUND",
                        "Show " + showId + " does not exist."));
    }

    /** Seats currently held by customers in checkout (Module 4 holds that are ACTIVE and not yet expired). */
    private Set<String> activelyHeldSeats(int showId, LocalDateTime now) {
        return seatHoldRepository.findByShowIdAndStatus(showId, HoldStatus.ACTIVE).stream()
                .filter(hold -> hold.getExpiresAt() != null && hold.getExpiresAt().isAfter(now))
                .flatMap(hold -> Arrays.stream(hold.getSeatNumbers().split(",")))
                .map(this::normaliseSeat)
                .filter(seat -> !seat.isEmpty())
                .collect(Collectors.toSet());
    }

    private BlockReason parseReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw HallOperationsException.badRequest("INVALID_BLOCK_REASON", "reason is required: MAINTENANCE or VIP.");
        }
        try {
            return BlockReason.valueOf(reason.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw HallOperationsException.badRequest("INVALID_BLOCK_REASON",
                    "Unknown reason '" + reason + "'. Use MAINTENANCE or VIP.");
        }
    }

    /** Trims, upper-cases and removes duplicates, e.g. [" 1a", "1A"] becomes ["1A"]. */
    private List<String> normaliseSeats(List<String> seatNos) {
        List<String> seats = seatNos == null ? List.of() : seatNos.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(this::normaliseSeat)
                .distinct()
                .toList();
        if (seats.isEmpty()) {
            throw HallOperationsException.badRequest("INVALID_REQUEST", "seatNos must list at least one seat.");
        }
        return seats;
    }

    private String normaliseSeat(String seatNo) {
        return seatNo.trim().toUpperCase(Locale.ROOT);
    }

    /** "1A" becomes "1"; "10B" becomes "10". */
    private String rowLabel(String seatNo) {
        String digits = seatNo.replaceAll("[^0-9].*$", "");
        return digits.isEmpty() ? seatNo : digits;
    }

    private int rowNumber(String seatNo) {
        try {
            return Integer.parseInt(rowLabel(seatNo));
        } catch (NumberFormatException ex) {
            return Integer.MAX_VALUE;
        }
    }

    private int countState(List<SeatMapResponse.SeatCell> cells, SeatState state) {
        return (int) cells.stream().filter(c -> c.getState() == state).count();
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
