// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.api.dto.BookingModels.CancelReceipt;
import com.group6.bms.api.dto.BookingModels.CheckoutReceipt;
import com.group6.bms.api.dto.BookingModels.SeatInfo;
import com.group6.bms.api.dto.BookingModels.ShowInfo;
import com.group6.bms.api.module2.HallOperationsService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * OSGi Declarative Services implementation of Module 2 (Elysia Yung Shi Xi, 23004935).
 *
 * How it maps to the Spring Boot version:
 * - @Component + service = HallOperationsService      ~ Spring @Service implementing the interface
 * - configurationPid + @Modified (ConfigAdmin)          ~ Spring @ConfigurationProperties("bms.hall")
 * - @Reference OPTIONAL + DYNAMIC + GREEDY              ~ Spring ObjectProvider (skip safely if a module is missing)
 * - own embedded H2 database via JdbcDataSource         ~ Spring Data JPA repositories
 *
 * Module 2 never reads Module 4's tables. It gets shows and bookings only through
 * Module 4's OSGi service (listShows, listBookings, cancelBooking): loose coupling between bundles.
 */
@Component(
        service = {HallOperationsService.class, HallAdminOperations.class},
        configurationPid = HallOperationsServiceImpl.PID,
        configurationPolicy = ConfigurationPolicy.OPTIONAL,
        immediate = true
)
public class HallOperationsServiceImpl implements HallOperationsService, HallAdminOperations {

    static final String PID = "com.group6.bms.module2.hall";
    static final String DEFAULT_JDBC_URL = "jdbc:h2:mem:osgi_bms_module2;DB_CLOSE_DELAY=-1";
    /** Shows scheduled by Module 2 get ids from 1001, so they never clash with Module 4's show ids. */
    static final int FIRST_M2_SHOW_ID = 1001;

    // ---------- Optional links to other modules (Module 2 still works when they are missing) ----------
    private volatile BookingLifecycleService bookingService;
    private volatile AuthLoyaltyService authLoyalty;
    private volatile NotificationAnalyticsService notifications;

    // ---------- Settings, changeable live through OSGi ConfigurationAdmin (PID com.group6.bms.module2.hall) ----------
    private volatile int defaultBufferMinutes = 20;
    private volatile int maxBufferMinutes = 120;
    private volatile LocalTime openingTime = LocalTime.of(9, 0);
    private volatile LocalTime lastShowStart = LocalTime.of(23, 30);
    /** M2.5 Hour the hall closes (24 = midnight); opening hours run from openingTime to this hour. */
    private volatile int closingHour = 24;
    /** Module 4's OSGi shows have no movie length, so imported shows use this length. */
    private volatile int importedShowDurationMinutes = 170;
    // M2.3 dynamic pricing rules (same defaults as bms.hall.* in Spring Boot)
    private volatile boolean dynamicPricingEnabled = true;
    private volatile int weekendSurchargePercent = 20;
    private volatile int peakSurchargePercent = 15;
    private volatile int peakStartHour = 18;
    private volatile int peakEndHour = 23;
    private volatile int earlyBirdDaysAhead = 3;
    private volatile int earlyBirdDiscountPercent = 10;
    private volatile int minPricePercent = 70;
    private volatile int maxPricePercent = 150;
    private volatile BigDecimal roundTo = new BigDecimal("0.50");

    private volatile Clock clock = Clock.systemDefaultZone();
    private DataSource dataSource;
    /** Only one write at a time (schedule, block, cancel). Never held while calling another module. */
    private final ReentrantLock writeLock = new ReentrantLock(true);

    // =====================================================================
    // OSGi lifecycle
    // =====================================================================

    @Activate
    protected void activate(Map<String, Object> properties) {
        applyConfig(properties);
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL(text(properties, "jdbcUrl", DEFAULT_JDBC_URL));
        ds.setUser("sa");
        ds.setPassword("");
        this.dataSource = ds;
        initSchemaAndSeedHalls();
        System.out.println("[OSGi Module 2] Activated HallOperationsService (buffer=" + defaultBufferMinutes
                + " min, opening hours " + openingTime + "-" + lastShowStart + ")");
    }

    @Modified
    protected void modified(Map<String, Object> properties) {
        applyConfig(properties);
        System.out.println("[OSGi Module 2] Settings changed live via ConfigAdmin -> buffer=" + defaultBufferMinutes
                + " min, opening hours " + openingTime + "-" + lastShowStart);
    }

    @Deactivate
    protected void deactivate() {
        System.out.println("[OSGi Module 2] Deactivated HallOperationsService (bundle stopped).");
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindBookingService")
    protected void bindBookingService(BookingLifecycleService service) {
        this.bookingService = service;
    }

    protected void unbindBookingService(BookingLifecycleService service) {
        if (this.bookingService == service) {
            this.bookingService = null;
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindAuthLoyalty")
    protected void bindAuthLoyalty(AuthLoyaltyService service) {
        this.authLoyalty = service;
    }

    protected void unbindAuthLoyalty(AuthLoyaltyService service) {
        if (this.authLoyalty == service) {
            this.authLoyalty = null;
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindNotifications")
    protected void bindNotifications(NotificationAnalyticsService service) {
        this.notifications = service;
    }

    protected void unbindNotifications(NotificationAnalyticsService service) {
        if (this.notifications == service) {
            this.notifications = null;
        }
    }

    /** Tests use a fixed clock so results do not depend on today's date. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    private void applyConfig(Map<String, Object> p) {
        if (p == null) {
            return;
        }
        int buffer = number(p, "defaultBufferMinutes", defaultBufferMinutes);
        int maxBuffer = number(p, "maxBufferMinutes", maxBufferMinutes);
        if (maxBuffer >= 0 && buffer >= 0 && buffer <= maxBuffer) {
            defaultBufferMinutes = buffer;
            maxBufferMinutes = maxBuffer;
        }
        LocalTime open = time(p, "openingTime", openingTime);
        LocalTime last = time(p, "lastShowStart", lastShowStart);
        if (!last.isBefore(open)) {
            openingTime = open;
            lastShowStart = last;
        }
        int closing = number(p, "closingHour", closingHour);
        if (closing > openingTime.getHour() && closing <= 24) {
            closingHour = closing;
        }
        int imported = number(p, "importedShowDurationMinutes", importedShowDurationMinutes);
        if (imported > 0) {
            importedShowDurationMinutes = imported;
        }

        // M2.3 pricing rules: a bad value is ignored and the old value is kept
        Object enabled = p.get("dynamicPricingEnabled");
        if (enabled != null) {
            dynamicPricingEnabled = Boolean.parseBoolean(enabled.toString().trim());
        }
        int weekend = number(p, "weekendSurchargePercent", weekendSurchargePercent);
        if (weekend >= 0 && weekend <= 200) {
            weekendSurchargePercent = weekend;
        }
        int peak = number(p, "peakSurchargePercent", peakSurchargePercent);
        if (peak >= 0 && peak <= 200) {
            peakSurchargePercent = peak;
        }
        int peakStart = number(p, "peakStartHour", peakStartHour);
        int peakEnd = number(p, "peakEndHour", peakEndHour);
        if (peakStart >= 0 && peakStart < peakEnd && peakEnd <= 24) {
            peakStartHour = peakStart;
            peakEndHour = peakEnd;
        }
        int earlyDays = number(p, "earlyBirdDaysAhead", earlyBirdDaysAhead);
        if (earlyDays >= 1) {
            earlyBirdDaysAhead = earlyDays;
        }
        int earlyPct = number(p, "earlyBirdDiscountPercent", earlyBirdDiscountPercent);
        if (earlyPct >= 0 && earlyPct < 100) {
            earlyBirdDiscountPercent = earlyPct;
        }
        int minPct = number(p, "minPricePercent", minPricePercent);
        int maxPct = number(p, "maxPricePercent", maxPricePercent);
        if (minPct > 0 && minPct <= 100 && maxPct >= 100) {
            minPricePercent = minPct;
            maxPricePercent = maxPct;
        }
        Object step = p.get("roundTo");
        if (step != null) {
            try {
                BigDecimal s = new BigDecimal(step.toString().trim());
                if (s.signum() > 0) {
                    roundTo = s;
                }
            } catch (NumberFormatException ignored) {
                // keep the old value
            }
        }
    }

    private void initSchemaAndSeedHalls() {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE IF NOT EXISTS m2_halls (
                        id INT PRIMARY KEY,
                        name VARCHAR(80) NOT NULL,
                        theater_name VARCHAR(120) NOT NULL,
                        seat_rows INT NOT NULL,
                        seats_per_row INT NOT NULL,
                        premium_from_row INT NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS m2_schedule (
                        show_id INT PRIMARY KEY,
                        hall_id INT NOT NULL,
                        movie_name VARCHAR(120) NOT NULL,
                        start_time TIMESTAMP NOT NULL,
                        duration_minutes INT NOT NULL,
                        classic_price INT NOT NULL,
                        premium_price INT NOT NULL,
                        status VARCHAR(20) NOT NULL,
                        source VARCHAR(10) NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS m2_seat_blocks (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        show_id INT NOT NULL,
                        seat_no VARCHAR(16) NOT NULL,
                        reason VARCHAR(20) NOT NULL,
                        note VARCHAR(255),
                        active BOOLEAN NOT NULL,
                        blocked_at TIMESTAMP NOT NULL,
                        blocked_by INT,
                        unblocked_at TIMESTAMP,
                        unblocked_by INT
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS m2_show_changes (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        show_id INT NOT NULL,
                        change_type VARCHAR(20) NOT NULL,
                        old_start TIMESTAMP NOT NULL,
                        new_start TIMESTAMP,
                        reason VARCHAR(255),
                        requested_by INT,
                        changed_at TIMESTAMP NOT NULL,
                        affected_bookings INT NOT NULL DEFAULT 0,
                        refunds_issued INT NOT NULL DEFAULT 0,
                        refund_failures INT NOT NULL DEFAULT 0,
                        notifications_sent INT NOT NULL DEFAULT 0
                    )""");
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM m2_halls")) {
                rs.next();
                if (rs.getInt(1) > 0) {
                    return; // keep data when the bundle is restarted
                }
            }
            // Hall 1 = the hall Module 4's OSGi shows run in (rows 1-2, seats A-F, row 2 premium = 12 seats)
            insertHall(conn, 1, "Hall 1 (Classic)", "GSC Mid Valley Megamall", 2, 6, 2);
            // Hall 2 = same recliner hall as the Spring Boot demo (rows 1-3, seats A-F, row 3 premium = 18 seats)
            insertHall(conn, 2, "Hall 2 (Recliner)", "Group 6 Cineplex - Hall 2", 3, 6, 3);
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to initialise Module 2 H2 database", ex);
        }
    }

    // =====================================================================
    // M2.1 Smart scheduling with cleaning-buffer conflict detection
    // =====================================================================

    /** Interface method (shared contract): does this slot clash with another show in the hall? */
    @Override
    public boolean hasSchedulingConflict(int theaterId, LocalDateTime startTime, int durationMinutes, int bufferMinutes) {
        requireHall(theaterId);
        validateDurationAndBuffer(durationMinutes, bufferMinutes);
        if (startTime == null) {
            throw new IllegalArgumentException("INVALID_REQUEST: startTime is required.");
        }
        syncFromModule4();
        return findConflict(theaterId, startTime, durationMinutes, bufferMinutes, null).isPresent();
    }

    @Override
    public List<Map<String, Object>> listHalls() {
        List<Map<String, Object>> halls = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM m2_halls ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Hall h = readHall(rs);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("hallId", h.id());
                m.put("hallName", h.name());
                m.put("theaterName", h.theaterName());
                m.put("totalSeats", h.totalSeats());
                halls.add(m);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to list halls", ex);
        }
        return halls;
    }

    @Override
    public Map<String, Object> checkSchedule(int hallId, String movieName, LocalDateTime startTime,
                                             int durationMinutes, Integer bufferMinutes) {
        Hall hall = requireHall(hallId);
        validateStartTime(startTime);
        int buffer = resolveBuffer(bufferMinutes);
        validateDurationAndBuffer(durationMinutes, buffer);
        syncFromModule4();
        return evaluate(hall, movieName, startTime, durationMinutes, buffer, null);
    }

    @Override
    public Map<String, Object> scheduleShow(int hallId, String movieName, LocalDateTime startTime, int durationMinutes,
                                            Integer bufferMinutes, int classicPrice, int premiumPrice,
                                            Integer requestedByUserId) {
        requireStaff(requestedByUserId);
        Hall hall = requireHall(hallId);
        if (movieName == null || movieName.isBlank()) {
            throw new IllegalArgumentException("INVALID_REQUEST: movieName is required.");
        }
        validateStartTime(startTime);
        int buffer = resolveBuffer(bufferMinutes);
        validateDurationAndBuffer(durationMinutes, buffer);
        if (classicPrice <= 0 || premiumPrice <= 0) {
            throw new IllegalArgumentException("INVALID_PRICE: Classic and premium prices must be more than RM 0.");
        }
        syncFromModule4(); // calls Module 4 BEFORE taking our lock

        LocalDateTime start = startTime.withSecond(0).withNano(0);
        writeLock.lock();
        try {
            // Check again under the lock, so two staff members cannot book the same slot at the same time
            Map<String, Object> check = evaluate(hall, movieName, start, durationMinutes, buffer, null);
            if (Boolean.TRUE.equals(check.get("conflict"))) {
                throw new IllegalStateException("SCHEDULING_CONFLICT: " + check.get("message"));
            }
            int showId = nextShowId();
            insertSchedule(new ScheduledShow(showId, hall.id(), movieName.trim(), start, durationMinutes,
                    classicPrice, premiumPrice, "ACTIVE", "M2"));
            System.out.println("[OSGi Module 2] Scheduled show " + showId + " (" + movieName + ") in hall "
                    + hall.id() + " at " + start);
            Map<String, Object> result = toMap(findShow(showId).orElseThrow(), hall, buffer);
            result.put("message", "Show scheduled. The hall is free again at " + result.get("hallFreeAt") + ".");
            return result;
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public List<Map<String, Object>> getHallSchedule(int hallId, LocalDate date) {
        Hall hall = requireHall(hallId);
        if (date == null) {
            throw new IllegalArgumentException("INVALID_REQUEST: date is required.");
        }
        syncFromModule4();
        return showsInHall(hall.id()).stream()
                .filter(s -> s.start().toLocalDate().equals(date))
                .sorted(Comparator.comparing(ScheduledShow::start))
                .map(s -> toMap(s, hall, defaultBufferMinutes))
                .toList();
    }

    /** Builds the check result; same fields and wording as the Spring Boot ScheduleCheckResponse. */
    private Map<String, Object> evaluate(Hall hall, String movieName, LocalDateTime start, int duration,
                                         int buffer, Integer excludeShowId) {
        LocalDateTime end = start.plusMinutes(duration);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hallId", hall.id());
        m.put("hallName", hall.name());
        m.put("movieName", movieName);
        m.put("requestedStart", start);
        m.put("requestedEnd", end);
        m.put("hallFreeAt", end.plusMinutes(buffer));
        m.put("durationMinutes", duration);
        m.put("bufferMinutes", buffer);

        Optional<ScheduledShow> clash = findConflict(hall.id(), start, duration, buffer, excludeShowId);
        if (clash.isEmpty()) {
            m.put("conflict", false);
            m.put("message", "No clash. The hall is free from " + start + " until " + end.plusMinutes(buffer)
                    + " (including a " + buffer + "-minute cleaning gap).");
            return m;
        }
        ScheduledShow other = clash.get();
        m.put("conflict", true);
        m.put("conflictingShowId", other.showId());
        m.put("conflictingMovieName", other.movieName());
        m.put("conflictingStart", other.start());
        m.put("conflictingEnd", other.end());
        m.put("message", "Clashes with show " + other.showId() + " (" + other.movieName() + ", " + other.start()
                + " to " + other.end() + ", plus a " + buffer + "-minute cleaning gap) in hall " + hall.id() + ".");
        return m;
    }

    /**
     * Earliest active show in the hall that overlaps the new one.
     * Two shows overlap when each starts before the other's end + cleaning gap (same rule as Spring Boot).
     */
    private Optional<ScheduledShow> findConflict(int hallId, LocalDateTime start, int duration, int buffer,
                                                 Integer excludeShowId) {
        LocalDateTime newBusyUntil = start.plusMinutes((long) duration + buffer);
        return showsInHall(hallId).stream()
                .filter(s -> excludeShowId == null || s.showId() != excludeShowId)
                .filter(ScheduledShow::isActive)
                .filter(s -> start.isBefore(s.end().plusMinutes(buffer)) && s.start().isBefore(newBusyUntil))
                .min(Comparator.comparing(ScheduledShow::start));
    }

    // =====================================================================
    // M2.2 Interactive seat map with maintenance or VIP seat blocking
    // =====================================================================

    /** Why a seat is taken off sale. */
    enum BlockReason { MAINTENANCE, VIP }

    /**
     * Interface method called by Module 4 before every seat hold and again at checkout (Gap 7).
     * It only answers yes or no and never throws for an ordinary seat.
     * It reads Module 2's own table only (no call back into Module 4, no lock), so it is safe
     * even though Module 4 calls it while holding its own booking lock.
     */
    @Override
    public boolean isSeatBlocked(int showId, String seatNo) {
        if (seatNo == null || seatNo.isBlank()) {
            return false;
        }
        // M2.4: every seat of a cancelled show counts as blocked, so Module 4 refuses new holds
        if (findShow(showId).map(s -> "CANCELLED".equals(s.status())).orElse(false)) {
            return true;
        }
        return activeBlocks(showId).containsKey(normaliseSeat(seatNo));
    }

    /** Interface method for other modules: same rules as the staff command, answer as a map. */
    @Override
    public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked) {
        return changeSeatBlocks(showId, seatNos, blockReason, null, blocked, null);
    }

    /**
     * M2.2 Block or unblock seats for one show. All-or-nothing: if any seat breaks a rule, nothing changes.
     * Blocking rules: valid reason, show not cancelled or started, seat not booked, not held, not already blocked.
     * Unblocking rule: every seat must currently be blocked.
     */
    @Override
    public Map<String, Object> changeSeatBlocks(int showId, List<String> seatNos, String reason, String note,
                                                boolean blocked, Integer requestedByUserId) {
        requireStaff(requestedByUserId);
        ScheduledShow show = requireShow(showId);
        List<String> seats = normaliseSeats(seatNos);
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, SeatView> seatsByNo = seatsOf(show); // may call Module 4, so done before our lock

        List<String> missing = seats.stream().filter(s -> !seatsByNo.containsKey(s)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("INVALID_SEAT_NO: Seat(s) " + String.join(", ", missing)
                    + " do not exist for show " + showId + ".");
        }

        writeLock.lock();
        try {
            Set<String> alreadyBlocked = activeBlocks(showId).keySet();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("showId", showId);
            result.put("seatNos", seats);

            if (blocked) {
                BlockReason why = parseReason(reason);
                if (!show.isActive()) {
                    throw new IllegalArgumentException("SHOW_CANCELLED: Show " + showId + " is cancelled.");
                }
                if (!show.start().isAfter(now)) {
                    throw new IllegalArgumentException("SHOW_STARTED: Show " + showId
                            + " has already started, so its seats can no longer be blocked.");
                }
                List<String> booked = seats.stream().filter(s -> seatsByNo.get(s).booked()).toList();
                if (!booked.isEmpty()) {
                    throw new IllegalStateException("SEAT_ALREADY_BOOKED: Seat(s) " + String.join(", ", booked)
                            + " are already booked and cannot be blocked.");
                }
                List<String> held = seats.stream().filter(s -> seatsByNo.get(s).held()).toList();
                if (!held.isEmpty()) {
                    throw new IllegalStateException("SEAT_HELD: Seat(s) " + String.join(", ", held)
                            + " are being held by a customer in checkout. Try again after the hold ends.");
                }
                List<String> duplicates = seats.stream().filter(alreadyBlocked::contains).toList();
                if (!duplicates.isEmpty()) {
                    throw new IllegalStateException("ALREADY_BLOCKED: Seat(s) " + String.join(", ", duplicates)
                            + " are already blocked.");
                }
                insertBlocks(showId, seats, why, note, now, requestedByUserId);
                System.out.println("[OSGi Module 2] Blocked seats " + seats + " (" + why + ") for show " + showId);
                result.put("action", "BLOCKED");
                result.put("reason", why.name());
                result.put("totalBlockedSeats", alreadyBlocked.size() + seats.size());
                result.put("message", "Blocked " + seats.size() + " seat(s) for " + why.name()
                        + ". Customers can no longer hold or book them.");
                return result;
            }

            List<String> notBlocked = seats.stream().filter(s -> !alreadyBlocked.contains(s)).toList();
            if (!notBlocked.isEmpty()) {
                throw new IllegalStateException("NOT_BLOCKED: Seat(s) " + String.join(", ", notBlocked)
                        + " are not blocked, so they cannot be unblocked.");
            }
            releaseBlocks(showId, seats, now, requestedByUserId);
            System.out.println("[OSGi Module 2] Unblocked seats " + seats + " for show " + showId);
            result.put("action", "UNBLOCKED");
            result.put("totalBlockedSeats", alreadyBlocked.size() - seats.size());
            result.put("message", "Unblocked " + seats.size() + " seat(s). They are on sale again.");
            return result;
        } finally {
            writeLock.unlock();
        }
    }

    /** M2.2 Seat map: every seat with its state (BOOKED, BLOCKED_*, HELD or AVAILABLE), grouped by row. */
    @Override
    public Map<String, Object> getSeatMap(int showId) {
        ScheduledShow show = requireShow(showId);
        Hall hall = requireHall(show.hallId());
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, SeatView> seats = seatsOf(show);
        Map<String, String[]> blocks = activeBlocks(showId); // seatNo -> {reason, note}
        boolean onSale = show.isActive() && now.isBefore(show.start());

        Map<String, List<Map<String, Object>>> byRow = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        seats.values().stream()
                .sorted(Comparator.comparingInt((SeatView v) -> rowNumber(v.seatNo())).thenComparing(SeatView::seatNo))
                .forEach(seat -> {
                    String[] block = blocks.get(seat.seatNo());
                    String state;
                    if (seat.booked()) {
                        state = "BOOKED";
                    } else if (block != null) {
                        state = "BLOCKED_" + block[0];
                    } else if (seat.held()) {
                        state = "HELD";
                    } else {
                        state = "AVAILABLE";
                    }
                    counts.merge(state.startsWith("BLOCKED") ? "BLOCKED" : state, 1, Integer::sum);
                    Map<String, Object> cell = new LinkedHashMap<>();
                    cell.put("seatNo", seat.seatNo());
                    cell.put("seatType", seat.seatType());
                    cell.put("basePrice", seat.basePrice());
                    cell.put("currentPrice", "AVAILABLE".equals(state) && onSale
                            ? quote(show, seat, now).get("finalPrice") : null);
                    cell.put("state", state);
                    cell.put("blockNote", block == null ? null : block[1]);
                    byRow.computeIfAbsent(String.valueOf(rowNumber(seat.seatNo())), k -> new ArrayList<>()).add(cell);
                });

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("showId", showId);
        m.put("movieName", show.movieName());
        m.put("hallName", hall.name());
        m.put("startTime", show.start());
        m.put("showStatus", statusLabel(show));
        m.put("totalSeats", seats.size());
        m.put("availableSeats", counts.getOrDefault("AVAILABLE", 0));
        m.put("heldSeats", counts.getOrDefault("HELD", 0));
        m.put("bookedSeats", counts.getOrDefault("BOOKED", 0));
        m.put("blockedSeats", counts.getOrDefault("BLOCKED", 0));
        List<Map<String, Object>> rows = new ArrayList<>();
        byRow.forEach((row, cells) -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("row", row);
            r.put("seats", cells);
            rows.add(r);
        });
        m.put("rows", rows);
        return m;
    }

    /** M2.2 Full block and unblock history for a show (audit trail), newest first. */
    @Override
    public List<Map<String, Object>> getSeatBlockHistory(int showId) {
        requireShow(showId);
        List<Map<String, Object>> history = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM m2_seat_blocks WHERE show_id = ? ORDER BY blocked_at DESC, id DESC")) {
            ps.setInt(1, showId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("seatNo", rs.getString("seat_no"));
                    m.put("reason", rs.getString("reason"));
                    m.put("note", rs.getString("note"));
                    m.put("active", rs.getBoolean("active"));
                    m.put("blockedAt", rs.getTimestamp("blocked_at").toLocalDateTime());
                    m.put("blockedBy", rs.getObject("blocked_by"));
                    Timestamp un = rs.getTimestamp("unblocked_at");
                    m.put("unblockedAt", un == null ? null : un.toLocalDateTime());
                    m.put("unblockedBy", rs.getObject("unblocked_by"));
                    history.add(m);
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read seat block history", ex);
        }
        return history;
    }

    /** One seat as Module 2 sees it: booked/held come from Module 4, the layout from the hall. */
    record SeatView(String seatNo, String seatType, int basePrice, boolean booked, boolean held) {}

    /**
     * Seats of a show. For a Module 4 show the live seat states come from Module 4's listShows().
     * For a show Module 2 scheduled itself (or if Module 4 is not running) the seats come from the hall layout.
     */
    Map<String, SeatView> seatsOf(ScheduledShow show) {
        Map<String, SeatView> seats = new LinkedHashMap<>();
        BookingLifecycleService m4 = this.bookingService;
        if (m4 != null && "M4".equals(show.source())) {
            try {
                for (ShowInfo info : m4.listShows()) {
                    if (info.showId() == show.showId()) {
                        for (SeatInfo s : info.seats()) {
                            seats.put(s.seatNo(), new SeatView(s.seatNo(), s.seatType(), s.price(), !s.available(), s.held()));
                        }
                        return seats;
                    }
                }
            } catch (RuntimeException ex) {
                System.err.println("[OSGi Module 2] Could not read Module 4 seats: " + ex.getMessage());
            }
        }
        Hall hall = requireHall(show.hallId());
        for (int row = 1; row <= hall.seatRows(); row++) {
            for (int i = 0; i < hall.seatsPerRow(); i++) {
                String seatNo = row + String.valueOf((char) ('A' + i));
                boolean premium = row >= hall.premiumFromRow();
                seats.put(seatNo, new SeatView(seatNo, premium ? "PREMIUM" : "CLASSIC",
                        premium ? show.premiumPrice() : show.classicPrice(), false, false));
            }
        }
        return seats;
    }

    /** Active blocks of a show: seatNo -> {reason, note}. */
    private Map<String, String[]> activeBlocks(int showId) {
        Map<String, String[]> blocks = new LinkedHashMap<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT seat_no, reason, note FROM m2_seat_blocks WHERE show_id = ? AND active = TRUE")) {
            ps.setInt(1, showId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    blocks.put(rs.getString("seat_no"), new String[]{rs.getString("reason"), rs.getString("note")});
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read seat blocks", ex);
        }
        return blocks;
    }

    /** Saves all new blocks in one transaction, so either every seat is blocked or none is. */
    private void insertBlocks(int showId, List<String> seats, BlockReason reason, String note,
                              LocalDateTime now, Integer userId) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO m2_seat_blocks (show_id, seat_no, reason, note, active, blocked_at, blocked_by) VALUES (?, ?, ?, ?, TRUE, ?, ?)")) {
                for (String seatNo : seats) {
                    ps.setInt(1, showId);
                    ps.setString(2, seatNo);
                    ps.setString(3, reason.name());
                    ps.setString(4, note);
                    ps.setTimestamp(5, Timestamp.valueOf(now));
                    ps.setObject(6, userId);
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to save seat blocks", ex);
        }
    }

    private void releaseBlocks(int showId, List<String> seats, LocalDateTime now, Integer userId) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE m2_seat_blocks SET active = FALSE, unblocked_at = ?, unblocked_by = ? WHERE show_id = ? AND seat_no = ? AND active = TRUE")) {
                for (String seatNo : seats) {
                    ps.setTimestamp(1, Timestamp.valueOf(now));
                    ps.setObject(2, userId);
                    ps.setInt(3, showId);
                    ps.setString(4, seatNo);
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to release seat blocks", ex);
        }
    }

    private BlockReason parseReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("INVALID_BLOCK_REASON: reason is required: MAINTENANCE or VIP.");
        }
        try {
            return BlockReason.valueOf(reason.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("INVALID_BLOCK_REASON: Unknown reason '" + reason
                    + "'. Use MAINTENANCE or VIP.");
        }
    }

    /** Trims, upper-cases and removes duplicates, e.g. [" 1a", "1A"] becomes ["1A"]. */
    private List<String> normaliseSeats(List<String> seatNos) {
        List<String> seats = seatNos == null ? List.of() : seatNos.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(HallOperationsServiceImpl::normaliseSeat)
                .distinct()
                .toList();
        if (seats.isEmpty()) {
            throw new IllegalArgumentException("INVALID_REQUEST: seatNos must list at least one seat.");
        }
        return seats;
    }

    private static String normaliseSeat(String seatNo) {
        return seatNo.trim().toUpperCase(Locale.ROOT);
    }

    // =====================================================================
    // M2.3 Dynamic ticket pricing engine
    // =====================================================================

    /**
     * Interface method called by Module 4 for every seat when a customer holds seats (Link 2).
     * Module 4 calls it before taking its booking lock and falls back to the base price if this throws.
     */
    @Override
    public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
        return (BigDecimal) getPriceQuote(showId, seatNo, bookingTime).get("finalPrice");
    }

    /** M2.3 Full price breakdown for one seat. Same as GET /pricing/quote in Spring Boot. */
    @Override
    public Map<String, Object> getPriceQuote(int showId, String seatNo, LocalDateTime bookingTime) {
        ScheduledShow show = requireShow(showId);
        if (seatNo == null || seatNo.isBlank()) {
            throw new IllegalArgumentException("INVALID_SEAT_NO: seatNo is required.");
        }
        String seat = normaliseSeat(seatNo);
        SeatView view = seatsOf(show).get(seat);
        if (view == null) {
            throw new IllegalArgumentException("INVALID_SEAT_NO: Seat " + seat + " does not exist for show " + showId + ".");
        }
        return quote(show, view, bookingTime != null ? bookingTime : LocalDateTime.now(clock));
    }

    /**
     * M2.3 Works out a seat's price at the moment of booking (same rules as Spring Boot).
     * Starts from the seat's base price (which already reflects the tier: classic or premium),
     * then multiplies by each rule that applies:
     *   weekend show +20%, peak-hour show (18:00-22:59) +15%, booked 3+ days ahead -10%.
     * The result is rounded to the nearest RM 0.50 and kept between 70% and 150% of the base price.
     */
    private Map<String, Object> quote(ScheduledShow show, SeatView seat, LocalDateTime bookedAt) {
        if (!show.isActive()) {
            throw new IllegalArgumentException("SHOW_CANCELLED: Show " + show.showId()
                    + " is cancelled, so its tickets can no longer be priced or sold.");
        }
        if (!bookedAt.isBefore(show.start())) {
            throw new IllegalArgumentException("SHOW_STARTED: Show " + show.showId()
                    + " has already started, so tickets can no longer be priced or sold.");
        }
        BigDecimal basePrice = BigDecimal.valueOf(seat.basePrice()).setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("showId", show.showId());
        q.put("seatNo", seat.seatNo());
        q.put("seatType", seat.seatType());
        q.put("showStart", show.start());
        q.put("bookingTime", bookedAt);
        q.put("basePrice", basePrice);
        q.put("dynamicPricingEnabled", dynamicPricingEnabled);

        List<String> rules = new ArrayList<>();
        if (!dynamicPricingEnabled) {
            q.put("finalPrice", basePrice);
            q.put("appliedRules", rules);
            q.put("limitApplied", false);
            return q;
        }

        BigDecimal price = basePrice;
        DayOfWeek day = show.start().getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            price = applyPercent(price, weekendSurchargePercent);
            rules.add("Weekend show +" + weekendSurchargePercent + "%");
        }
        int startHour = show.start().getHour();
        if (startHour >= peakStartHour && startHour < peakEndHour) {
            price = applyPercent(price, peakSurchargePercent);
            rules.add("Peak hours (" + peakStartHour + ":00-" + (peakEndHour - 1) + ":59) +" + peakSurchargePercent + "%");
        }
        long daysAhead = ChronoUnit.DAYS.between(bookedAt.toLocalDate(), show.start().toLocalDate());
        if (daysAhead >= earlyBirdDaysAhead) {
            price = applyPercent(price, -earlyBirdDiscountPercent);
            rules.add("Early bird (" + daysAhead + " days ahead) -" + earlyBirdDiscountPercent + "%");
        }

        // Round first, then apply the limits, so the rounded price can never fall outside them
        price = roundToStep(price, RoundingMode.HALF_UP);
        BigDecimal min = roundToStep(percentOf(basePrice, minPricePercent), RoundingMode.CEILING);
        BigDecimal max = roundToStep(percentOf(basePrice, maxPricePercent), RoundingMode.FLOOR);
        boolean limited = false;
        if (price.compareTo(min) < 0) {
            price = min;
            limited = true;
            rules.add("Minimum price limit (" + minPricePercent + "% of base)");
        } else if (price.compareTo(max) > 0) {
            price = max;
            limited = true;
            rules.add("Maximum price limit (" + maxPricePercent + "% of base)");
        }
        q.put("finalPrice", price);
        q.put("appliedRules", rules);
        q.put("limitApplied", limited);
        return q;
    }

    /** M2.3 The pricing rules currently in force. Same as GET /pricing/rules in Spring Boot. */
    @Override
    public Map<String, Object> getPricingRules() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("dynamicPricingEnabled", dynamicPricingEnabled);
        r.put("weekendSurchargePercent", weekendSurchargePercent);
        r.put("peakSurchargePercent", peakSurchargePercent);
        r.put("peakHours", peakStartHour + ":00-" + (peakEndHour - 1) + ":59");
        r.put("earlyBirdDaysAhead", earlyBirdDaysAhead);
        r.put("earlyBirdDiscountPercent", earlyBirdDiscountPercent);
        r.put("minPricePercent", minPricePercent);
        r.put("maxPricePercent", maxPricePercent);
        r.put("roundTo", roundTo);
        r.put("seatTier", "Applied through each seat's base price (CLASSIC or PREMIUM)");
        r.put("configPid", PID);
        return r;
    }

    /** price x (100 + percent) / 100, e.g. +20 adds 20%, -10 takes off 10%. */
    private static BigDecimal applyPercent(BigDecimal price, int percent) {
        return price.multiply(BigDecimal.valueOf(100L + percent)).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal percentOf(BigDecimal price, int percent) {
        return price.multiply(BigDecimal.valueOf(percent)).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }

    /** Rounds to a multiple of roundTo (RM 0.50). HALF_UP = nearest, CEILING = up, FLOOR = down. */
    private BigDecimal roundToStep(BigDecimal price, RoundingMode mode) {
        BigDecimal step = roundTo;
        return price.divide(step, 0, mode).multiply(step).setScale(2, RoundingMode.HALF_UP);
    }

    // =====================================================================
    // M2.4 Show cancellation or rescheduling with affected-booking detection
    // =====================================================================

    /** Interface method: booking references of the confirmed (not cancelled) bookings for a show. */
    @Override
    public List<String> detectAffectedBookings(int showId) {
        requireShow(showId);
        return confirmedBookings(showId).stream().map(CheckoutReceipt::bookingReference).toList();
    }

    /**
     * M2.4 The cinema cancels a show. Steps (same as Spring Boot):
     *  1. Check the show exists, is not already cancelled and has not started.
     *  2. Mark it cancelled, so it frees the hall and Module 4 refuses new holds straight away
     *     (isSeatBlocked answers true for every seat of a cancelled show).
     *  3. Ask Module 4 to cancel every confirmed booking with a 100% refund (cinemaInitiated = true),
     *     one booking at a time, so one failure does not undo the others.
     *  4. Alert each affected customer through Module 3 (skipped and logged if Module 3 is missing).
     */
    @Override
    public Map<String, Object> cancelShow(int showId, String reason, Integer requestedByUserId) {
        requireStaff(requestedByUserId);
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) {
            throw new IllegalArgumentException("INVALID_REQUEST: reason is required.");
        }
        requireShow(showId); // may copy Module 4's shows, so done before our lock

        // Steps 1 and 2
        ScheduledShow show;
        long logId;
        writeLock.lock();
        try {
            show = requireShow(showId);
            ensureChangeable(show);
            updateShow(showId, "status", "CANCELLED");
            logId = insertChange(showId, "CANCELLED", show.start(), null, why, requestedByUserId);
        } finally {
            writeLock.unlock();
        }
        System.out.println("[OSGi Module 2] Show " + showId + " cancelled: " + why);

        // Step 3: refunds through Module 4 (called outside our lock)
        List<CheckoutReceipt> affected = confirmedBookings(showId);
        List<Map<String, Object>> refunds = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        BookingLifecycleService m4 = this.bookingService;
        for (CheckoutReceipt booking : affected) {
            if (m4 == null) {
                failures.add(booking.bookingReference() + ": Module 4 unavailable, refund not issued");
                continue;
            }
            try {
                CancelReceipt cancelled = m4.cancelBooking(booking.bookingReference(),
                        "Show cancelled by cinema: " + why, true);
                Map<String, Object> line = new LinkedHashMap<>();
                line.put("bookingReference", cancelled.bookingReference());
                line.put("refundPercent", cancelled.refundPercent());
                line.put("refundAmount", cancelled.refundAmount());
                refunds.add(line);
            } catch (RuntimeException ex) {
                System.err.println("[OSGi Module 2] Refund failed for booking " + booking.bookingReference()
                        + " of cancelled show " + showId + ": " + ex.getMessage());
                failures.add(booking.bookingReference() + ": " + ex.getMessage());
            }
        }

        // Step 4: customer alerts, only after the cancellation and refunds are done
        int[] alerts = notifyCustomers(affected, "SHOW_CANCELLED", "Your booking for " + show.movieName() + " on "
                + show.start() + " has been cancelled by the cinema (" + why + "). A full refund has been issued.");
        updateChangeCounts(logId, affected.size(), refunds.size(), failures.size(), alerts[0]);

        Map<String, Object> m = changeResult(show, "CANCELLED", show.start(), null, why, affected, alerts);
        m.put("refunds", refunds);
        m.put("refundFailures", failures);
        m.put("message", "Show cancelled. " + refunds.size() + " of " + affected.size()
                + " booking(s) fully refunded." + (failures.isEmpty() ? "" : " Some refunds need follow-up."));
        return m;
    }

    /**
     * M2.4 The cinema moves a show to a new time.
     * The new time must be valid (future, within opening hours, different from now) and must not clash with
     * another show in the hall (the show's own old slot is ignored). Customers keep their seats and are alerted.
     */
    @Override
    public Map<String, Object> rescheduleShow(int showId, LocalDateTime newStartTime, Integer bufferMinutes,
                                              String reason, Integer requestedByUserId) {
        requireStaff(requestedByUserId);
        LocalDateTime newStart = newStartTime == null ? null : newStartTime.withSecond(0).withNano(0);
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        requireShow(showId); // may copy Module 4's shows, so done before our lock

        ScheduledShow show;
        long logId;
        writeLock.lock();
        try {
            show = requireShow(showId);
            ensureChangeable(show);
            validateStartTime(newStart);
            if (newStart.equals(show.start())) {
                throw new IllegalArgumentException("SAME_TIME: The new start time is the same as the current one.");
            }
            int buffer = resolveBuffer(bufferMinutes);
            validateDurationAndBuffer(show.durationMinutes(), buffer);
            Map<String, Object> check = evaluate(requireHall(show.hallId()), show.movieName(), newStart,
                    show.durationMinutes(), buffer, showId);
            if (Boolean.TRUE.equals(check.get("conflict"))) {
                throw new IllegalStateException("SCHEDULING_CONFLICT: " + check.get("message"));
            }
            updateShow(showId, "start_time", Timestamp.valueOf(newStart));
            logId = insertChange(showId, "RESCHEDULED", show.start(), newStart, why, requestedByUserId);
        } finally {
            writeLock.unlock();
        }
        System.out.println("[OSGi Module 2] Show " + showId + " moved from " + show.start() + " to " + newStart);
        // Module 4 keeps its own copy of the show time (used for its refund tiers), so ask it to update that too.
        // Called after our lock is released, like every other call to Module 4, to keep the lock order one-way.
        boolean module4Updated = "M4".equals(show.source()) && syncTimeToModule4(showId, newStart);

        List<CheckoutReceipt> affected = confirmedBookings(showId);
        int[] alerts = notifyCustomers(affected, "SHOW_RESCHEDULED", "Your booking for " + show.movieName()
                + " has moved from " + show.start() + " to " + newStart + (why == null ? "." : " (" + why + ")."));
        updateChangeCounts(logId, affected.size(), 0, 0, alerts[0]);

        Map<String, Object> m = changeResult(show, "RESCHEDULED", show.start(), newStart, why, affected, alerts);
        m.put("refunds", List.of());
        m.put("refundFailures", List.of());
        m.put("message", "Show moved to " + newStart + ". " + affected.size()
                + " booking(s) keep their seats and have been alerted.");
        m.put("module4TimeUpdated", module4Updated);
        if ("M4".equals(show.source()) && !module4Updated) {
            m.put("note", "Module 4 could not be updated, so its own copy of the show time is unchanged; "
                    + "Module 2's schedule and pricing use the new time.");
        }
        return m;
    }

    /**
     * Asks Module 4 to store a rescheduled show's new start time, so its show list and refund tiers use it.
     * Returns false if Module 4 is not running, does not know the show or the call fails; the reschedule itself stands.
     */
    private boolean syncTimeToModule4(int showId, LocalDateTime newStart) {
        BookingLifecycleService m4 = this.bookingService;
        if (m4 == null) {
            return false;
        }
        try {
            return m4.updateShowDateTime(showId, newStart);
        } catch (RuntimeException ex) {
            System.err.println("[OSGi Module 2] Could not update Module 4's show time: " + ex.getMessage());
            return false;
        }
    }

    /** M2.4 Cancellation and rescheduling history for a show, newest first. */
    @Override
    public List<Map<String, Object>> getShowChanges(int showId) {
        requireShow(showId);
        List<Map<String, Object>> changes = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM m2_show_changes WHERE show_id = ? ORDER BY changed_at DESC, id DESC")) {
            ps.setInt(1, showId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("changeType", rs.getString("change_type"));
                    m.put("oldStartTime", rs.getTimestamp("old_start").toLocalDateTime());
                    Timestamp ns = rs.getTimestamp("new_start");
                    m.put("newStartTime", ns == null ? null : ns.toLocalDateTime());
                    m.put("reason", rs.getString("reason"));
                    m.put("requestedBy", rs.getObject("requested_by"));
                    m.put("changedAt", rs.getTimestamp("changed_at").toLocalDateTime());
                    m.put("affectedBookings", rs.getInt("affected_bookings"));
                    m.put("refundsIssued", rs.getInt("refunds_issued"));
                    m.put("refundFailures", rs.getInt("refund_failures"));
                    m.put("notificationsSent", rs.getInt("notifications_sent"));
                    changes.add(m);
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read show changes", ex);
        }
        return changes;
    }

    private void ensureChangeable(ScheduledShow show) {
        if ("CANCELLED".equals(show.status())) {
            throw new IllegalStateException("SHOW_ALREADY_CANCELLED: Show " + show.showId() + " is already cancelled.");
        }
        if (!show.start().isAfter(LocalDateTime.now(clock))) {
            throw new IllegalArgumentException("SHOW_STARTED: Show " + show.showId()
                    + " has already started, so it can no longer be cancelled or moved.");
        }
    }

    /** SCHEDULED, RESCHEDULED or CANCELLED. */
    private String statusLabel(ScheduledShow show) {
        if (!show.isActive()) {
            return show.status();
        }
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM m2_show_changes WHERE show_id = ? AND change_type = 'RESCHEDULED'")) {
            ps.setInt(1, show.showId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0 ? "RESCHEDULED" : "SCHEDULED";
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read show status", ex);
        }
    }

    /** Confirmed bookings of a show, asked from Module 4 (empty if Module 4 is not running). */
    private List<CheckoutReceipt> confirmedBookings(int showId) {
        BookingLifecycleService m4 = this.bookingService;
        if (m4 == null) {
            return List.of();
        }
        try {
            return m4.listBookings().stream()
                    .filter(b -> b.showId() == showId && "CONFIRMED".equals(b.status()))
                    .toList();
        } catch (RuntimeException ex) {
            System.err.println("[OSGi Module 2] Could not read Module 4 bookings: " + ex.getMessage());
            return List.of();
        }
    }

    /** Sends one alert per customer. Returns {sent, skipped}. */
    private int[] notifyCustomers(List<CheckoutReceipt> affected, String eventType, String message) {
        List<Integer> userIds = affected.stream().map(CheckoutReceipt::userId).distinct().toList();
        NotificationAnalyticsService m3 = this.notifications;
        if (m3 == null) {
            if (!userIds.isEmpty()) {
                System.out.println("[OSGi Module 2] Module 3 unavailable; " + userIds.size() + " alert(s) not sent: " + message);
            }
            return new int[]{0, userIds.size()};
        }
        int sent = 0;
        for (Integer userId : userIds) {
            try {
                m3.dispatchSimulatedNotification(userId, "EMAIL", eventType, message);
                sent++;
            } catch (RuntimeException ex) {
                System.err.println("[OSGi Module 2] Alert to user " + userId + " failed: " + ex.getMessage());
            }
        }
        return new int[]{sent, userIds.size() - sent};
    }

    private Map<String, Object> changeResult(ScheduledShow show, String type, LocalDateTime oldStart,
                                             LocalDateTime newStart, String reason, List<CheckoutReceipt> affected,
                                             int[] alerts) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("showId", show.showId());
        m.put("changeType", type);
        m.put("movieName", show.movieName());
        m.put("oldStartTime", oldStart);
        m.put("newStartTime", newStart);
        m.put("reason", reason);
        m.put("affectedBookings", affected.stream().map(CheckoutReceipt::bookingReference).toList());
        m.put("notificationsSent", alerts[0]);
        m.put("notificationsSkipped", alerts[1]);
        return m;
    }

    private void updateShow(int showId, String column, Object value) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE m2_schedule SET " + column + " = ? WHERE show_id = ?")) {
            ps.setObject(1, value);
            ps.setInt(2, showId);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to update show " + showId, ex);
        }
    }

    private long insertChange(int showId, String type, LocalDateTime oldStart, LocalDateTime newStart,
                              String reason, Integer userId) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO m2_show_changes (show_id, change_type, old_start, new_start, reason, requested_by, changed_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, showId);
            ps.setString(2, type);
            ps.setTimestamp(3, Timestamp.valueOf(oldStart));
            ps.setTimestamp(4, newStart == null ? null : Timestamp.valueOf(newStart));
            ps.setString(5, reason);
            ps.setObject(6, userId);
            ps.setTimestamp(7, Timestamp.valueOf(LocalDateTime.now(clock)));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to save show change", ex);
        }
    }

    private void updateChangeCounts(long logId, int affected, int refunds, int failures, int sent) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE m2_show_changes SET affected_bookings = ?, refunds_issued = ?, refund_failures = ?, notifications_sent = ? WHERE id = ?")) {
            ps.setInt(1, affected);
            ps.setInt(2, refunds);
            ps.setInt(3, failures);
            ps.setInt(4, sent);
            ps.setLong(5, logId);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to update show change counts", ex);
        }
    }

    // =====================================================================
    // M2.5 Automated hall occupancy and utilisation calculation
    // =====================================================================

    /** Interface method: a show's occupancy as a percentage from 0 to 100 (see getOccupancy). */
    @Override
    public double calculateHallOccupancyRate(int showId) {
        return ((Number) getOccupancy(showId).get("occupancyPercent")).doubleValue();
    }

    /**
     * M2.5 How full a show is: booked seats / sellable seats x 100 (same rule as Spring Boot).
     * Blocked seats (M2.2) cannot be sold, so they are left out of the sellable total.
     * Held seats are shown separately and do not count as booked until the customer pays.
     */
    @Override
    public Map<String, Object> getOccupancy(int showId) {
        ScheduledShow show = requireShow(showId);
        Collection<SeatView> seats = seatsOf(show).values();
        Set<String> blocked = activeBlocks(showId).keySet();

        int total = seats.size();
        int booked = (int) seats.stream().filter(SeatView::booked).count();
        int blockedCount = (int) seats.stream().filter(s -> !s.booked() && blocked.contains(s.seatNo())).count();
        int heldCount = (int) seats.stream()
                .filter(s -> !s.booked() && !blocked.contains(s.seatNo()) && s.held()).count();

        boolean cancelled = !show.isActive();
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
                .map(CheckoutReceipt::totalPaid)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("showId", showId);
        m.put("movieName", show.movieName());
        m.put("hallName", requireHall(show.hallId()).name());
        m.put("startTime", show.start());
        m.put("showStatus", statusLabel(show));
        m.put("totalSeats", total);
        m.put("blockedSeats", cancelled ? total - booked : blockedCount);
        m.put("sellableSeats", sellable);
        m.put("bookedSeats", booked);
        m.put("heldSeats", cancelled ? 0 : heldCount);
        m.put("availableSeats", cancelled ? 0 : Math.max(0, sellable - booked - heldCount));
        m.put("occupancyPercent", percent);
        m.put("occupancyLevel", level);
        m.put("confirmedRevenue", revenue);
        return m;
    }

    /**
     * M2.5 How busy a hall is on one day: screening minutes / opening minutes x 100.
     * Opening hours run from openingTime to closingHour (09:00-24:00 by default = 900 minutes).
     * Also reports cleaning time, idle time and the average occupancy of the day's shows.
     */
    @Override
    public Map<String, Object> getHallUtilisation(int hallId, LocalDate date) {
        Hall hall = requireHall(hallId);
        if (date == null) {
            throw new IllegalArgumentException("INVALID_REQUEST: date is required.");
        }
        syncFromModule4();
        int openMinute = openingTime.toSecondOfDay() / 60;
        int openingMinutes = Math.max(1, closingHour * 60 - openMinute);
        int buffer = defaultBufferMinutes;

        List<ScheduledShow> dayShows = showsInHall(hallId).stream()
                .filter(s -> s.start().toLocalDate().equals(date))
                .sorted(Comparator.comparing(ScheduledShow::start))
                .toList();
        List<ScheduledShow> active = dayShows.stream().filter(ScheduledShow::isActive).toList();

        List<Map<String, Object>> lines = new ArrayList<>();
        double occupancySum = 0;
        for (ScheduledShow s : active) {
            double occ = ((Number) getOccupancy(s.showId()).get("occupancyPercent")).doubleValue();
            occupancySum += occ;
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("showId", s.showId());
            line.put("movieName", s.movieName());
            line.put("startTime", s.start());
            line.put("endTime", s.end());
            line.put("occupancyPercent", occ);
            lines.add(line);
        }
        int screening = active.stream().mapToInt(ScheduledShow::durationMinutes).sum();
        int cleaning = active.size() * buffer;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hallId", hall.id());
        m.put("hallName", hall.name());
        m.put("date", date);
        m.put("openingHours", openingTime + "-" + String.format("%02d:00", closingHour));
        m.put("openingMinutes", openingMinutes);
        m.put("showCount", active.size());
        m.put("cancelledShows", dayShows.size() - active.size());
        m.put("screeningMinutes", screening);
        m.put("cleaningMinutes", cleaning);
        m.put("idleMinutes", Math.max(0, openingMinutes - screening - cleaning));
        m.put("utilisationPercent", oneDecimal(Math.min(100.0, screening * 100.0 / openingMinutes)));
        m.put("averageOccupancyPercent", lines.isEmpty() ? 0.0 : oneDecimal(occupancySum / lines.size()));
        m.put("shows", lines);
        return m;
    }

    /** Which other modules are plugged in right now, plus the current settings (for m2:status). */
    @Override
    public Map<String, Object> getStatus() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("module4Booking", bookingService != null ? "BOUND" : "UNAVAILABLE");
        m.put("module3Notifications", notifications != null ? "BOUND" : "UNAVAILABLE");
        m.put("module5Auth", authLoyalty != null ? "BOUND" : "UNAVAILABLE");
        m.put("halls", listHalls().size());
        m.put("defaultBufferMinutes", defaultBufferMinutes);
        m.put("openingHours", openingTime + "-" + String.format("%02d:00", closingHour) + " (last show " + lastShowStart + ")");
        m.put("dynamicPricingEnabled", dynamicPricingEnabled);
        m.put("configPid", PID);
        return m;
    }

    private static double oneDecimal(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    // =====================================================================
    // Copying Module 4's shows into Module 2's hall schedule
    // =====================================================================

    /**
     * Adds any Module 4 show that Module 2 has not seen yet to the hall schedule.
     * After that, Module 2 owns the show's time slot (M2.4 reschedule changes it here).
     * Module 4 is called before our lock is taken, so the two bundles can never wait on each other.
     */
    void syncFromModule4() {
        BookingLifecycleService m4 = this.bookingService;
        if (m4 == null) {
            return; // Module 4 not running: Module 2 works with its own shows only
        }
        List<ShowInfo> shows;
        try {
            shows = m4.listShows();
        } catch (RuntimeException ex) {
            System.err.println("[OSGi Module 2] Could not read Module 4 shows: " + ex.getMessage());
            return;
        }
        writeLock.lock();
        try {
            for (ShowInfo show : shows) {
                if (findShow(show.showId()).isPresent()) {
                    continue;
                }
                int hallId = hallIdFor(show);
                insertSchedule(new ScheduledShow(show.showId(), hallId, show.movieName(), show.showDateTime(),
                        importedShowDurationMinutes, priceOf(show, "CLASSIC"), priceOf(show, "PREMIUM"),
                        "ACTIVE", "M4"));
            }
        } finally {
            writeLock.unlock();
        }
    }

    /** Finds the hall for a Module 4 show by cinema name, or adds a hall that matches its seat layout. */
    private int hallIdFor(ShowInfo show) {
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT id FROM m2_halls WHERE theater_name = ? ORDER BY id")) {
                ps.setString(1, show.theaterName());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getInt(1);
                    }
                }
            }
            int rows = 0;
            int premiumFrom = Integer.MAX_VALUE;
            for (SeatInfo seat : show.seats()) {
                int row = rowNumber(seat.seatNo());
                rows = Math.max(rows, row);
                if ("PREMIUM".equalsIgnoreCase(seat.seatType())) {
                    premiumFrom = Math.min(premiumFrom, row);
                }
            }
            rows = Math.max(rows, 1);
            int perRow = Math.max(1, show.seats().size() / rows);
            int newId;
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) + 1 FROM m2_halls")) {
                rs.next();
                newId = rs.getInt(1);
            }
            insertHall(conn, newId, "Hall " + newId, show.theaterName(), rows, perRow,
                    premiumFrom == Integer.MAX_VALUE ? rows + 1 : premiumFrom);
            return newId;
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to map Module 4 show to a hall", ex);
        }
    }

    private int priceOf(ShowInfo show, String seatType) {
        return show.seats().stream()
                .filter(s -> seatType.equalsIgnoreCase(s.seatType()))
                .mapToInt(SeatInfo::price)
                .min()
                .orElse(0);
    }

    // =====================================================================
    // Checks shared by the use cases
    // =====================================================================

    /** Module 5 role check: only cinema staff or admins may change the schedule (skipped if Module 5 is missing). */
    private void requireStaff(Integer userId) {
        AuthLoyaltyService m5 = this.authLoyalty;
        if (m5 == null) {
            System.out.println("[OSGi Module 2] Module 5 unavailable; staff role not checked (userId=" + userId + ").");
            return;
        }
        if (userId == null) {
            throw new SecurityException("STAFF_ID_REQUIRED: requestedByUserId is required so the staff role can be checked.");
        }
        if (!m5.hasRole(userId, "CINEMA_STAFF") && !m5.hasRole(userId, "ADMIN")) {
            throw new SecurityException("ACCESS_DENIED: User " + userId + " is not cinema staff or an administrator.");
        }
    }

    private void validateStartTime(LocalDateTime start) {
        if (start == null) {
            throw new IllegalArgumentException("INVALID_REQUEST: startTime is required.");
        }
        if (!start.isAfter(LocalDateTime.now(clock))) {
            throw new IllegalArgumentException("START_IN_PAST: Shows can only be scheduled in the future.");
        }
        LocalTime t = start.toLocalTime();
        if (t.isBefore(openingTime) || t.isAfter(lastShowStart)) {
            throw new IllegalArgumentException("OUTSIDE_OPERATING_HOURS: Shows must start between "
                    + openingTime + " and " + lastShowStart + ".");
        }
    }

    private void validateDurationAndBuffer(int durationMinutes, int bufferMinutes) {
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("INVALID_DURATION: Movie duration must be more than 0 minutes.");
        }
        if (bufferMinutes < 0 || bufferMinutes > maxBufferMinutes) {
            throw new IllegalArgumentException("INVALID_BUFFER: Cleaning gap must be between 0 and "
                    + maxBufferMinutes + " minutes.");
        }
    }

    private int resolveBuffer(Integer requested) {
        return requested != null ? requested : defaultBufferMinutes;
    }

    // =====================================================================
    // Database helpers (Module 2's own tables only)
    // =====================================================================

    /** One hall. Seats are rows 1..seatRows and letters A.., e.g. 1A..2F. */
    record Hall(int id, String name, String theaterName, int seatRows, int seatsPerRow, int premiumFromRow) {
        int totalSeats() {
            return seatRows * seatsPerRow;
        }
    }

    /** One show in Module 2's hall schedule. */
    record ScheduledShow(int showId, int hallId, String movieName, LocalDateTime start, int durationMinutes,
                         int classicPrice, int premiumPrice, String status, String source) {
        LocalDateTime end() {
            return start.plusMinutes(durationMinutes);
        }

        boolean isActive() {
            return "ACTIVE".equals(status);
        }
    }

    Hall requireHall(int hallId) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM m2_halls WHERE id = ?")) {
            ps.setInt(1, hallId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("HALL_NOT_FOUND: Hall " + hallId + " does not exist.");
                }
                return readHall(rs);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read hall " + hallId, ex);
        }
    }

    Optional<ScheduledShow> findShow(int showId) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM m2_schedule WHERE show_id = ?")) {
            ps.setInt(1, showId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(readShow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read show " + showId, ex);
        }
    }

    /** Finds a show (copying Module 4's shows first, so its show ids work too). */
    ScheduledShow requireShow(int showId) {
        Optional<ScheduledShow> show = findShow(showId);
        if (show.isEmpty()) {
            syncFromModule4();
            show = findShow(showId);
        }
        return show.orElseThrow(() -> new IllegalArgumentException("SHOW_NOT_FOUND: Show " + showId + " does not exist."));
    }

    private List<ScheduledShow> showsInHall(int hallId) {
        List<ScheduledShow> shows = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM m2_schedule WHERE hall_id = ?")) {
            ps.setInt(1, hallId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    shows.add(readShow(rs));
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read hall " + hallId + " schedule", ex);
        }
        return shows;
    }

    private int nextShowId() {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COALESCE(MAX(show_id), ?) + 1 FROM m2_schedule WHERE show_id >= ?")) {
            ps.setInt(1, FIRST_M2_SHOW_ID - 1);
            ps.setInt(2, FIRST_M2_SHOW_ID);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to create a show id", ex);
        }
    }

    private void insertSchedule(ScheduledShow s) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("INSERT INTO m2_schedule VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, s.showId());
            ps.setInt(2, s.hallId());
            ps.setString(3, s.movieName());
            ps.setTimestamp(4, Timestamp.valueOf(s.start()));
            ps.setInt(5, s.durationMinutes());
            ps.setInt(6, s.classicPrice());
            ps.setInt(7, s.premiumPrice());
            ps.setString(8, s.status());
            ps.setString(9, s.source());
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to save show " + s.showId(), ex);
        }
    }

    private void insertHall(Connection conn, int id, String name, String theaterName, int rows, int perRow,
                            int premiumFromRow) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO m2_halls VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, id);
            ps.setString(2, name);
            ps.setString(3, theaterName);
            ps.setInt(4, rows);
            ps.setInt(5, perRow);
            ps.setInt(6, premiumFromRow);
            ps.executeUpdate();
        }
    }

    private Hall readHall(ResultSet rs) throws SQLException {
        return new Hall(rs.getInt("id"), rs.getString("name"), rs.getString("theater_name"),
                rs.getInt("seat_rows"), rs.getInt("seats_per_row"), rs.getInt("premium_from_row"));
    }

    private ScheduledShow readShow(ResultSet rs) throws SQLException {
        return new ScheduledShow(rs.getInt("show_id"), rs.getInt("hall_id"), rs.getString("movie_name"),
                rs.getTimestamp("start_time").toLocalDateTime(), rs.getInt("duration_minutes"),
                rs.getInt("classic_price"), rs.getInt("premium_price"), rs.getString("status"), rs.getString("source"));
    }

    private Map<String, Object> toMap(ScheduledShow s, Hall hall, int buffer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("showId", s.showId());
        m.put("hallId", hall.id());
        m.put("hallName", hall.name());
        m.put("movieName", s.movieName());
        m.put("start", s.start());
        m.put("end", s.end());
        m.put("hallFreeAt", s.end().plusMinutes(buffer));
        m.put("durationMinutes", s.durationMinutes());
        m.put("bufferMinutes", buffer);
        m.put("classicPrice", s.classicPrice());
        m.put("premiumPrice", s.premiumPrice());
        m.put("status", s.status());
        m.put("source", s.source());
        return m;
    }

    // =====================================================================
    // Small helpers
    // =====================================================================

    static int rowNumber(String seatNo) {
        String digits = seatNo == null ? "" : seatNo.replaceAll("\\D", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits);
    }

    private static int number(Map<String, Object> p, String key, int fallback) {
        Object v = p.get(key);
        if (v == null) {
            return fallback;
        }
        try {
            return v instanceof Number n ? n.intValue() : Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static LocalTime time(Map<String, Object> p, String key, LocalTime fallback) {
        Object v = p.get(key);
        if (v == null) {
            return fallback;
        }
        try {
            return LocalTime.parse(v.toString().trim());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static String text(Map<String, Object> p, String key, String fallback) {
        Object v = p == null ? null : p.get(key);
        return v == null || v.toString().isBlank() ? fallback : v.toString();
    }
}
