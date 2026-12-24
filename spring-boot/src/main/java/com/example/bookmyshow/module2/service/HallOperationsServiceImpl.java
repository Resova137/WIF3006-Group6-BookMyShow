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
import com.example.bookmyshow.module2.dto.HallUtilisationResponse;
import com.example.bookmyshow.module2.dto.OccupancyResponse;
import com.example.bookmyshow.module2.dto.PriceQuoteResponse;
import com.example.bookmyshow.module2.dto.ScheduleCheckResponse;
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.dto.SeatBlockResponse;
import com.example.bookmyshow.module2.dto.SeatMapResponse;
import com.example.bookmyshow.module2.dto.ShowCancelRequest;
import com.example.bookmyshow.module2.dto.ShowChangeResponse;
import com.example.bookmyshow.module2.dto.ShowRescheduleRequest;
import com.example.bookmyshow.module2.enums.BlockReason;
import com.example.bookmyshow.module2.enums.SeatState;
import com.example.bookmyshow.module2.enums.ShowChangeType;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.exception.HallOperationsException;
import com.example.bookmyshow.module2.model.SeatBlock;
import com.example.bookmyshow.module2.model.ShowChangeLog;
import com.example.bookmyshow.module2.repository.AffectedBookingRepository;
import com.example.bookmyshow.module2.repository.HallShowRepository;
import com.example.bookmyshow.module2.repository.SeatBlockRepository;
import com.example.bookmyshow.module2.repository.ShowChangeLogRepository;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module4.dto.CancelBookingRequest;
import com.example.bookmyshow.module4.dto.CancelBookingResponse;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.SeatHoldRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.temporal.ChronoUnit;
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
 *  - M2.3 Dynamic ticket pricing engine (weekend, peak hours, early bird, seat tier, price limits).
 *  - M2.4 Show cancellation or rescheduling with affected-booking detection.
 *  - M2.5 Automated hall occupancy and utilisation calculation.
 */
@Service
public class HallOperationsServiceImpl implements HallOperationsService {

    private static final Logger log = LoggerFactory.getLogger(HallOperationsServiceImpl.class);

    private final HallShowRepository hallShowRepository;
    private final SeatBlockRepository seatBlockRepository;
    /** Module 4's seat holds, read only (to show HELD seats and refuse blocking them). */
    private final SeatHoldRepository seatHoldRepository;
    private final ShowChangeLogRepository showChangeLogRepository;
    /** Module 4's bookings, read only (refunds always go through Module 4's own cancel method). */
    private final AffectedBookingRepository affectedBookingRepository;
    private final TheaterRepository theaterRepository;
    private final MovieRepository movieRepository;
    private final HallOperationsProperties properties;
    private final Clock clock;
    /** Link to Module 5 for staff role checks (CINEMA_STAFF or ADMIN); optional, so Module 2 still starts if Module 5 is absent. */
    private final ObjectProvider<AuthLoyaltyService> authLoyaltyProvider;
    /** Optional link to Module 4 for full refunds when the cinema cancels a show (Gap 4). */
    private final ObjectProvider<BookingLifecycleService> bookingLifecycleProvider;
    /** Optional link to Module 3 for customer alerts when a show is cancelled or moved (Link 9). */
    private final ObjectProvider<NotificationAnalyticsService> notificationProvider;
    /** Used where each step must be saved on its own before the next (cancel and reschedule). */
    private final TransactionTemplate transactionTemplate;

    public HallOperationsServiceImpl(HallShowRepository hallShowRepository,
                                     SeatBlockRepository seatBlockRepository,
                                     SeatHoldRepository seatHoldRepository,
                                     ShowChangeLogRepository showChangeLogRepository,
                                     AffectedBookingRepository affectedBookingRepository,
                                     TheaterRepository theaterRepository,
                                     MovieRepository movieRepository,
                                     HallOperationsProperties properties,
                                     Clock clock,
                                     ObjectProvider<AuthLoyaltyService> authLoyaltyProvider,
                                     ObjectProvider<BookingLifecycleService> bookingLifecycleProvider,
                                     ObjectProvider<NotificationAnalyticsService> notificationProvider,
                                     PlatformTransactionManager transactionManager) {
        this.hallShowRepository = hallShowRepository;
        this.seatBlockRepository = seatBlockRepository;
        this.seatHoldRepository = seatHoldRepository;
        this.showChangeLogRepository = showChangeLogRepository;
        this.affectedBookingRepository = affectedBookingRepository;
        this.theaterRepository = theaterRepository;
        this.movieRepository = movieRepository;
        this.properties = properties;
        this.clock = clock;
        this.authLoyaltyProvider = authLoyaltyProvider;
        this.bookingLifecycleProvider = bookingLifecycleProvider;
        this.notificationProvider = notificationProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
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
        return createShow(request);
    }

    /**
     * Same as scheduleShow but without the staff check; used only by Module2DataInitializer
     * to load the demo data at start-up (there is no staff user at that point).
     */
    @Transactional
    public ScheduledShowResponse scheduleShowAsSystem(ScheduleShowRequest request) {
        return createShow(request);
    }

    private ScheduledShowResponse createShow(ScheduleShowRequest request) {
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
        // M2.4: every seat of a cancelled show counts as blocked, so Module 4 refuses new holds
        if (isCancelled(showId)) {
            return true;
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
        return applySeatBlocks(showId, request);
    }

    /** Same as changeSeatBlocks but without the staff check; used only by Module2DataInitializer. */
    @Transactional
    public SeatBlockResponse changeSeatBlocksAsSystem(int showId, SeatBlockRequest request) {
        return applySeatBlocks(showId, request);
    }

    private SeatBlockResponse applySeatBlocks(int showId, SeatBlockRequest request) {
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
            if (isCancelled(showId)) {
                throw HallOperationsException.badRequest("SHOW_CANCELLED", "Show " + showId + " is cancelled.");
            }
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
        String showStatus = statusOf(showId);
        boolean showOnSale = hasStartTime(show) && now.isBefore(startOf(show))
                && !ShowChangeType.CANCELLED.name().equals(showStatus);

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
                    BigDecimal currentPrice = (state == SeatState.AVAILABLE && showOnSale)
                            ? getPriceQuote(showId, seat.getSeatNo(), now).getFinalPrice()
                            : null;
                    return SeatMapResponse.SeatCell.builder()
                            .seatNo(seat.getSeatNo())
                            .seatType(seat.getSeatType() == null ? null : seat.getSeatType().name())
                            .basePrice(seat.getPrice())
                            .currentPrice(currentPrice)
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
                .showStatus(showStatus)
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
    // M2.3 Dynamic ticket pricing engine
    // =====================================================================

    /**
     * Interface method called by Module 4 for every seat when a customer holds seats (Link 2).
     * Returns the final price only; see getPriceQuote for the full breakdown.
     */
    @Override
    @Transactional(readOnly = true)
    public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
        return getPriceQuote(showId, seatNo, bookingTime).getFinalPrice();
    }

    /**
     * M2.3 Works out a seat's price at the moment of booking.
     * Starts from the seat's base price (which already reflects the seat tier: classic or premium),
     * then multiplies by each rule that applies:
     *   weekend show +20%, peak-hour show (18:00-22:59) +15%, booked 3+ days ahead -10%.
     * The result is kept between 70% and 150% of the base price and rounded to the nearest RM 0.50.
     */
    @Transactional(readOnly = true)
    public PriceQuoteResponse getPriceQuote(int showId, String seatNo, LocalDateTime bookingTime) {
        Show show = getShow(showId);
        if (seatNo == null || seatNo.isBlank()) {
            throw HallOperationsException.badRequest("INVALID_SEAT_NO", "seatNo is required.");
        }
        String seat = normaliseSeat(seatNo);
        ShowSeat showSeat = show.getShowSeatList().stream()
                .filter(s -> s.getSeatNo().equals(seat))
                .findFirst()
                .orElseThrow(() -> HallOperationsException.badRequest("INVALID_SEAT_NO",
                        "Seat " + seat + " does not exist for show " + showId + "."));
        if (!hasStartTime(show)) {
            throw HallOperationsException.badRequest("SHOW_NOT_SCHEDULED", "Show " + showId + " has no start time.");
        }

        if (isCancelled(showId)) {
            throw HallOperationsException.badRequest("SHOW_CANCELLED",
                    "Show " + showId + " is cancelled, so its tickets can no longer be priced or sold.");
        }

        LocalDateTime showStart = startOf(show);
        LocalDateTime bookedAt = bookingTime != null ? bookingTime : LocalDateTime.now(clock);
        if (!bookedAt.isBefore(showStart)) {
            throw HallOperationsException.badRequest("SHOW_STARTED",
                    "Show " + showId + " has already started, so tickets can no longer be priced or sold.");
        }

        BigDecimal basePrice = BigDecimal.valueOf(showSeat.getPrice()).setScale(2, RoundingMode.HALF_UP);
        PriceQuoteResponse.PriceQuoteResponseBuilder quote = PriceQuoteResponse.builder()
                .showId(showId)
                .seatNo(seat)
                .seatType(showSeat.getSeatType() == null ? null : showSeat.getSeatType().name())
                .showStart(showStart)
                .bookingTime(bookedAt)
                .basePrice(basePrice)
                .dynamicPricingEnabled(properties.isDynamicPricingEnabled());

        if (!properties.isDynamicPricingEnabled()) {
            return quote.finalPrice(basePrice).appliedRules(List.of()).limitApplied(false).build();
        }

        List<String> rules = new ArrayList<>();
        BigDecimal price = basePrice;

        DayOfWeek day = showStart.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            price = applyPercent(price, properties.getWeekendSurchargePercent());
            rules.add("Weekend show +" + properties.getWeekendSurchargePercent() + "%");
        }

        int startHour = showStart.getHour();
        if (startHour >= properties.getPeakStartHour() && startHour < properties.getPeakEndHour()) {
            price = applyPercent(price, properties.getPeakSurchargePercent());
            rules.add("Peak hours (" + properties.getPeakStartHour() + ":00-" + (properties.getPeakEndHour() - 1)
                    + ":59) +" + properties.getPeakSurchargePercent() + "%");
        }

        long daysAhead = ChronoUnit.DAYS.between(bookedAt.toLocalDate(), showStart.toLocalDate());
        if (daysAhead >= properties.getEarlyBirdDaysAhead()) {
            price = applyPercent(price, -properties.getEarlyBirdDiscountPercent());
            rules.add("Early bird (" + daysAhead + " days ahead) -" + properties.getEarlyBirdDiscountPercent() + "%");
        }

        // Round first, then apply the limits, so the rounded price can never fall outside them
        price = roundToStep(price, RoundingMode.HALF_UP);
        BigDecimal min = roundToStep(percentOf(basePrice, properties.getMinPricePercent()), RoundingMode.CEILING);
        BigDecimal max = roundToStep(percentOf(basePrice, properties.getMaxPricePercent()), RoundingMode.FLOOR);
        boolean limited = false;
        if (price.compareTo(min) < 0) {
            price = min;
            limited = true;
            rules.add("Minimum price limit (" + properties.getMinPricePercent() + "% of base)");
        } else if (price.compareTo(max) > 0) {
            price = max;
            limited = true;
            rules.add("Maximum price limit (" + properties.getMaxPricePercent() + "% of base)");
        }

        return quote.finalPrice(price).appliedRules(rules).limitApplied(limited).build();
    }

    /** M2.3 The pricing rules currently in force (shown on the demo page and in the report). */
    public Map<String, Object> getPricingRules() {
        Map<String, Object> rules = new LinkedHashMap<>();
        rules.put("dynamicPricingEnabled", properties.isDynamicPricingEnabled());
        rules.put("weekendSurchargePercent", properties.getWeekendSurchargePercent());
        rules.put("peakSurchargePercent", properties.getPeakSurchargePercent());
        rules.put("peakHours", properties.getPeakStartHour() + ":00-" + (properties.getPeakEndHour() - 1) + ":59");
        rules.put("earlyBirdDaysAhead", properties.getEarlyBirdDaysAhead());
        rules.put("earlyBirdDiscountPercent", properties.getEarlyBirdDiscountPercent());
        rules.put("minPricePercent", properties.getMinPricePercent());
        rules.put("maxPricePercent", properties.getMaxPricePercent());
        rules.put("roundTo", properties.getRoundTo());
        rules.put("seatTier", "Applied through each seat's base price (CLASSIC or PREMIUM)");
        return rules;
    }

    // =====================================================================
    // M2.4 Show cancellation or rescheduling with affected-booking detection
    // =====================================================================

    /** Interface method: booking references of the confirmed (not cancelled) bookings for a show. */
    @Override
    @Transactional(readOnly = true)
    public List<String> detectAffectedBookings(int showId) {
        getShow(showId);
        return confirmedBookings(showId).stream().map(BookingOrder::getBookingReference).toList();
    }

    /**
     * M2.4 The cinema cancels a show. Steps, each saved before the next:
     *  1. Check the show exists, is not already cancelled and has not started.
     *  2. Mark it cancelled, so it frees the hall and Module 4 refuses new holds straight away.
     *  3. Ask Module 4 to cancel every confirmed booking with a 100% refund (cinemaInitiated = true).
     *  4. Alert each affected customer through Module 3 (skipped and logged if Module 3 is missing).
     */
    public ShowChangeResponse cancelShow(int showId, ShowCancelRequest request) {
        requireStaff(request.getRequestedByUserId());
        String reason = request.getReason() == null ? "" : request.getReason().trim();
        if (reason.isEmpty()) {
            throw HallOperationsException.badRequest("INVALID_REQUEST", "reason is required.");
        }

        // Steps 1 and 2
        ShowChangeLog changeLog = transactionTemplate.execute(status -> {
            Show show = getShow(showId);
            ensureChangeable(show);
            return showChangeLogRepository.save(ShowChangeLog.builder()
                    .showId(showId)
                    .changeType(ShowChangeType.CANCELLED)
                    .oldStartTime(startOf(show))
                    .reason(reason)
                    .requestedByUserId(request.getRequestedByUserId())
                    .changedAt(LocalDateTime.now(clock))
                    .build());
        });
        String movieName = movieNameOf(showId);
        List<BookingOrder> affected = readAffected(showId);

        // Step 3: refunds through Module 4, one booking at a time so one failure does not undo the others
        List<ShowChangeResponse.RefundLine> refunds = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        BookingLifecycleService m4 = bookingLifecycleProvider.getIfAvailable();
        for (BookingOrder booking : affected) {
            if (m4 == null) {
                failures.add(booking.getBookingReference() + ": Module 4 unavailable, refund not issued");
                continue;
            }
            try {
                CancelBookingResponse cancelled = m4.cancelBooking(booking.getBookingReference(),
                        CancelBookingRequest.builder()
                                .reason("Show cancelled by cinema: " + reason)
                                .cinemaInitiated(true)
                                .build());
                refunds.add(ShowChangeResponse.RefundLine.builder()
                        .bookingReference(cancelled.getBookingReference())
                        .refundPercent(cancelled.getRefundPercent())
                        .refundAmount(cancelled.getRefundAmount())
                        .build());
            } catch (RuntimeException ex) {
                log.warn("[Module 2] Refund failed for booking {} of cancelled show {}: {}",
                        booking.getBookingReference(), showId, ex.getMessage());
                failures.add(booking.getBookingReference() + ": " + ex.getMessage());
            }
        }

        // Step 4: customer alerts, only after the cancellation and refunds are saved
        int[] alerts = notifyCustomers(affected, "SHOW_CANCELLED",
                "Your booking for " + movieName + " on " + changeLog.getOldStartTime()
                        + " has been cancelled by the cinema (" + reason + "). A full refund has been issued.");

        transactionTemplate.executeWithoutResult(status -> {
            changeLog.setAffectedBookings(affected.size());
            changeLog.setRefundsIssued(refunds.size());
            changeLog.setRefundFailures(failures.size());
            changeLog.setNotificationsSent(alerts[0]);
            showChangeLogRepository.save(changeLog);
        });
        log.info("[Module 2] Cancelled show {}: {} booking(s), {} refund(s), {} failure(s).",
                showId, affected.size(), refunds.size(), failures.size());

        return ShowChangeResponse.builder()
                .showId(showId)
                .changeType(ShowChangeType.CANCELLED.name())
                .movieName(movieName)
                .oldStartTime(changeLog.getOldStartTime())
                .reason(reason)
                .affectedBookings(affected.stream().map(BookingOrder::getBookingReference).toList())
                .refunds(refunds)
                .refundFailures(failures)
                .notificationsSent(alerts[0])
                .notificationsSkipped(alerts[1])
                .message("Show cancelled. " + refunds.size() + " of " + affected.size()
                        + " booking(s) fully refunded." + (failures.isEmpty() ? "" : " Some refunds need follow-up."))
                .build();
    }

    /**
     * M2.4 The cinema moves a show to a new time.
     * The new time must be valid (future, within opening hours, different from now) and must not clash with
     * another show in the hall (the show's own old slot is ignored). Customers keep their seats and are alerted.
     */
    public ShowChangeResponse rescheduleShow(int showId, ShowRescheduleRequest request) {
        requireStaff(request.getRequestedByUserId());
        LocalDateTime newStart = request.getNewStartTime() == null ? null
                : request.getNewStartTime().withSecond(0).withNano(0);
        String reason = request.getReason() == null || request.getReason().isBlank() ? null : request.getReason().trim();

        ShowChangeLog changeLog = transactionTemplate.execute(status -> {
            Show show = getShow(showId);
            ensureChangeable(show);
            validateStartTime(newStart);
            LocalDateTime oldStart = startOf(show);
            if (newStart.equals(oldStart)) {
                throw HallOperationsException.badRequest("SAME_TIME", "The new start time is the same as the current one.");
            }
            ScheduleCheckResponse check = evaluate(show.getTheater(), show.getMovie(), newStart,
                    resolveBuffer(request.getBufferMinutes()), showId);
            if (check.isConflict()) {
                throw HallOperationsException.conflict("SCHEDULING_CONFLICT", check.getMessage());
            }
            show.setDate(toDate(newStart.toLocalDate()));
            show.setTime(newStart.toLocalTime());
            hallShowRepository.save(show);
            return showChangeLogRepository.save(ShowChangeLog.builder()
                    .showId(showId)
                    .changeType(ShowChangeType.RESCHEDULED)
                    .oldStartTime(oldStart)
                    .newStartTime(newStart)
                    .reason(reason)
                    .requestedByUserId(request.getRequestedByUserId())
                    .changedAt(LocalDateTime.now(clock))
                    .build());
        });
        String movieName = movieNameOf(showId);
        List<BookingOrder> affected = readAffected(showId);

        int[] alerts = notifyCustomers(affected, "SHOW_RESCHEDULED",
                "Your booking for " + movieName + " has moved from " + changeLog.getOldStartTime() + " to "
                        + newStart + (reason == null ? "." : " (" + reason + ")."));

        transactionTemplate.executeWithoutResult(status -> {
            changeLog.setAffectedBookings(affected.size());
            changeLog.setNotificationsSent(alerts[0]);
            showChangeLogRepository.save(changeLog);
        });
        log.info("[Module 2] Rescheduled show {} from {} to {} ({} booking(s) affected).",
                showId, changeLog.getOldStartTime(), newStart, affected.size());

        return ShowChangeResponse.builder()
                .showId(showId)
                .changeType(ShowChangeType.RESCHEDULED.name())
                .movieName(movieName)
                .oldStartTime(changeLog.getOldStartTime())
                .newStartTime(newStart)
                .reason(reason)
                .affectedBookings(affected.stream().map(BookingOrder::getBookingReference).toList())
                .refunds(List.of())
                .refundFailures(List.of())
                .notificationsSent(alerts[0])
                .notificationsSkipped(alerts[1])
                .message("Show moved to " + newStart + ". " + affected.size()
                        + " booking(s) keep their seats and have been alerted.")
                .build();
    }

    /** M2.4 Cancellation and rescheduling history for a show, newest first. */
    @Transactional(readOnly = true)
    public List<ShowChangeLog> getShowChanges(int showId) {
        getShow(showId);
        return showChangeLogRepository.findByShowIdOrderByChangedAtDesc(showId);
    }

    // =====================================================================
    // M2.5 Automated hall occupancy and utilisation calculation
    // =====================================================================

    /** Interface method: a show's occupancy as a percentage from 0 to 100 (see getOccupancy). */
    @Override
    @Transactional(readOnly = true)
    public double calculateHallOccupancyRate(int showId) {
        return getOccupancy(showId).getOccupancyPercent();
    }

    /**
     * M2.5 How full a show is: booked seats / sellable seats x 100.
     * Blocked seats (M2.2) cannot be sold, so they are left out of the sellable total.
     * Held seats are shown separately and do not count as booked until the customer pays.
     */
    @Transactional(readOnly = true)
    public OccupancyResponse getOccupancy(int showId) {
        Show show = getShow(showId);
        String status = statusOf(showId);
        LocalDateTime now = LocalDateTime.now(clock);
        List<ShowSeat> seats = show.getShowSeatList();
        Set<String> blocked = seatBlockRepository.findByShowIdAndActiveTrue(showId).stream()
                .map(SeatBlock::getSeatNo).collect(Collectors.toSet());
        Set<String> held = activelyHeldSeats(showId, now);

        int total = seats.size();
        int booked = (int) seats.stream().filter(seat -> !seat.isAvailable()).count();
        int blockedCount = (int) seats.stream()
                .filter(seat -> seat.isAvailable() && blocked.contains(seat.getSeatNo())).count();
        int heldCount = (int) seats.stream()
                .filter(seat -> seat.isAvailable() && !blocked.contains(seat.getSeatNo()) && held.contains(seat.getSeatNo()))
                .count();

        boolean cancelled = ShowChangeType.CANCELLED.name().equals(status);
        int sellable = cancelled ? 0 : total - blockedCount;
        double percent = sellable == 0 ? 0.0 : oneDecimal(booked * 100.0 / sellable);

        String level;
        if (cancelled) {
            level = "CANCELLED";
        } else if (sellable > 0 && booked >= sellable) {
            level = "SOLD_OUT";
        } else if (percent >= 70) {
            level = "HIGH";
        } else if (percent >= 30) {
            level = "MEDIUM";
        } else {
            level = "LOW";
        }

        BigDecimal revenue = confirmedBookings(showId).stream()
                .map(BookingOrder::getTotalPaid)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        return OccupancyResponse.builder()
                .showId(showId)
                .movieName(show.getMovie() == null ? null : show.getMovie().getMovieName())
                .theaterName(show.getTheater() == null ? null : show.getTheater().getName())
                .startTime(hasStartTime(show) ? startOf(show) : null)
                .showStatus(status)
                .totalSeats(total)
                .blockedSeats(cancelled ? total - booked : blockedCount)
                .sellableSeats(sellable)
                .bookedSeats(booked)
                .heldSeats(cancelled ? 0 : heldCount)
                .availableSeats(cancelled ? 0 : Math.max(0, sellable - booked - heldCount))
                .occupancyPercent(percent)
                .occupancyLevel(level)
                .confirmedRevenue(revenue)
                .build();
    }

    /**
     * M2.5 How busy a hall is on one day: screening minutes / opening minutes x 100.
     * Opening hours run from bms.hall.opening-time to bms.hall.closing-hour (09:00-24:00 by default).
     * Also reports cleaning time, idle time and the average occupancy of the day's shows.
     */
    @Transactional(readOnly = true)
    public HallUtilisationResponse getHallUtilisation(int theaterId, LocalDate date) {
        Theater theater = getTheater(theaterId);
        int openMinute = properties.getOpeningTime().toSecondOfDay() / 60;
        int openingMinutes = Math.max(1, properties.getClosingHour() * 60 - openMinute);
        int buffer = properties.getDefaultBufferMinutes();

        List<Show> dayShows = hallShowRepository.findByTheater_Id(theaterId).stream()
                .filter(this::hasStartTime)
                .filter(s -> startOf(s).toLocalDate().equals(date))
                .sorted(Comparator.comparing(this::startOf))
                .toList();
        List<Show> active = dayShows.stream().filter(this::isActive).toList();

        List<HallUtilisationResponse.ShowLine> lines = active.stream()
                .map(s -> HallUtilisationResponse.ShowLine.builder()
                        .showId(s.getId())
                        .movieName(s.getMovie().getMovieName())
                        .startTime(startOf(s))
                        .endTime(startOf(s).plusMinutes(durationOf(s.getMovie())))
                        .occupancyPercent(getOccupancy(s.getId()).getOccupancyPercent())
                        .build())
                .toList();

        int screening = active.stream().mapToInt(s -> durationOf(s.getMovie())).sum();
        int cleaning = active.size() * buffer;
        double average = lines.isEmpty() ? 0.0
                : oneDecimal(lines.stream().mapToDouble(HallUtilisationResponse.ShowLine::getOccupancyPercent).average().orElse(0));

        return HallUtilisationResponse.builder()
                .theaterId(theater.getId())
                .theaterName(theater.getName())
                .date(date)
                .openingHours(properties.getOpeningTime() + "-" + String.format("%02d:00", properties.getClosingHour()))
                .openingMinutes(openingMinutes)
                .showCount(active.size())
                .cancelledShows(dayShows.size() - active.size())
                .screeningMinutes(screening)
                .cleaningMinutes(cleaning)
                .idleMinutes(Math.max(0, openingMinutes - screening - cleaning))
                .utilisationPercent(oneDecimal(Math.min(100.0, screening * 100.0 / openingMinutes)))
                .averageOccupancyPercent(average)
                .shows(lines)
                .build();
    }

    // =====================================================================
    // Demo page support
    // =====================================================================

    /** Halls, movies and shows for the Module 2 demo page's drop-down lists. */
    @Transactional(readOnly = true)
    public Map<String, Object> getOverview() {
        List<Map<String, Object>> halls = theaterRepository.findAll().stream()
                .sorted(Comparator.comparingInt(Theater::getId))
                .map(t -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("theaterId", t.getId());
                    m.put("name", t.getName());
                    m.put("location", t.getLocation());
                    m.put("seatCount", t.getTheaterSeatList() == null ? 0 : t.getTheaterSeatList().size());
                    return m;
                })
                .toList();
        List<Map<String, Object>> movies = movieRepository.findAll().stream()
                .sorted(Comparator.comparingInt(Movie::getId))
                .map(mv -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("movieId", mv.getId());
                    m.put("name", mv.getMovieName());
                    m.put("durationMinutes", durationOf(mv));
                    return m;
                })
                .toList();
        List<Map<String, Object>> shows = hallShowRepository.findAll().stream()
                .filter(this::hasStartTime)
                .sorted(Comparator.comparing(this::startOf))
                .map(sh -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("showId", sh.getId());
                    m.put("theaterId", sh.getTheater() == null ? null : sh.getTheater().getId());
                    m.put("movieName", sh.getMovie() == null ? null : sh.getMovie().getMovieName());
                    m.put("startTime", startOf(sh));
                    m.put("status", statusOf(sh.getId()));
                    return m;
                })
                .toList();
        Map<String, Object> overview = new LinkedHashMap<>();
        overview.put("halls", halls);
        overview.put("movies", movies);
        overview.put("shows", shows);
        return overview;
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

    /** A cancelled show (M2.4) no longer occupies the hall. */
    private boolean isActive(Show show) {
        return !isCancelled(show.getId());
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

    /** A show can only be cancelled or moved if it is not cancelled already and has not started. */
    private void ensureChangeable(Show show) {
        if (isCancelled(show.getId())) {
            throw HallOperationsException.conflict("SHOW_ALREADY_CANCELLED", "Show " + show.getId() + " is already cancelled.");
        }
        if (!hasStartTime(show)) {
            throw HallOperationsException.badRequest("SHOW_NOT_SCHEDULED", "Show " + show.getId() + " has no start time.");
        }
        if (!startOf(show).isAfter(LocalDateTime.now(clock))) {
            throw HallOperationsException.badRequest("SHOW_STARTED",
                    "Show " + show.getId() + " has already started, so it can no longer be cancelled or moved.");
        }
    }

    private boolean isCancelled(int showId) {
        return showChangeLogRepository.existsByShowIdAndChangeType(showId, ShowChangeType.CANCELLED);
    }

    /** SCHEDULED, RESCHEDULED or CANCELLED. */
    private String statusOf(int showId) {
        if (isCancelled(showId)) {
            return ShowChangeType.CANCELLED.name();
        }
        return showChangeLogRepository.existsByShowIdAndChangeType(showId, ShowChangeType.RESCHEDULED)
                ? ShowChangeType.RESCHEDULED.name()
                : "SCHEDULED";
    }

    private List<BookingOrder> confirmedBookings(int showId) {
        return affectedBookingRepository.findByShowIdAndStatusOrderByCreatedAtAsc(showId, BookingStatus.CONFIRMED);
    }

    private List<BookingOrder> readAffected(int showId) {
        List<BookingOrder> list = transactionTemplate.execute(status -> confirmedBookings(showId));
        return list == null ? List.of() : list;
    }

    private String movieNameOf(int showId) {
        return transactionTemplate.execute(status -> {
            Show show = getShow(showId);
            return show.getMovie() == null ? "your movie" : show.getMovie().getMovieName();
        });
    }

    /**
     * Sends one simulated alert per affected customer through Module 3.
     * Returns {sent, skipped}; a missing Module 3 or a failed alert never undoes the change (group rule 2).
     */
    private int[] notifyCustomers(List<BookingOrder> affected, String eventType, String message) {
        List<Integer> userIds = affected.stream().map(BookingOrder::getUserId).distinct().toList();
        NotificationAnalyticsService m3 = notificationProvider.getIfAvailable();
        if (m3 == null) {
            if (!userIds.isEmpty()) {
                log.info("[Module 2] Module 3 unavailable; {} alert(s) not sent: {}", userIds.size(), message);
            }
            return new int[]{0, userIds.size()};
        }
        int sent = 0;
        for (Integer userId : userIds) {
            try {
                m3.dispatchSimulatedNotification(userId, "EMAIL", eventType, message);
                sent++;
            } catch (RuntimeException ex) {
                log.warn("[Module 2] Alert to user {} failed: {}", userId, ex.getMessage());
            }
        }
        return new int[]{sent, userIds.size() - sent};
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

    /** price x (100 + percent) / 100, e.g. +20 adds 20%, -10 takes off 10%. */
    private BigDecimal applyPercent(BigDecimal price, int percent) {
        return price.multiply(BigDecimal.valueOf(100L + percent)).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }

    private BigDecimal percentOf(BigDecimal price, int percent) {
        return price.multiply(BigDecimal.valueOf(percent)).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }

    /**
     * Rounds to a multiple of bms.hall.round-to (RM 0.50 by default).
     * HALF_UP = nearest (38.64 becomes 38.50), CEILING = up, FLOOR = down.
     */
    private BigDecimal roundToStep(BigDecimal price, RoundingMode mode) {
        BigDecimal step = properties.getRoundTo();
        if (step == null || step.signum() <= 0) {
            return price.setScale(2, mode);
        }
        return price.divide(step, 0, mode).multiply(step).setScale(2, RoundingMode.HALF_UP);
    }

    /** Rounds to one decimal place, e.g. 33.333 becomes 33.3. */
    private double oneDecimal(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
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
                .status(statusOf(show.getId()))
                .build();
    }
}
