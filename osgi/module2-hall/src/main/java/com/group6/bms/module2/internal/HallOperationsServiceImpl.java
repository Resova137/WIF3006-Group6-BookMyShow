// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import com.group6.bms.api.dto.BookingModels.SeatInfo;
import com.group6.bms.api.dto.BookingModels.ShowInfo;
import com.group6.bms.api.module2.HallOperationsService;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    // ---------- Settings, changeable live through OSGi ConfigurationAdmin (PID com.group6.bms.module2.hall) ----------
    private volatile int defaultBufferMinutes = 20;
    private volatile int maxBufferMinutes = 120;
    private volatile LocalTime openingTime = LocalTime.of(9, 0);
    private volatile LocalTime lastShowStart = LocalTime.of(23, 30);
    /** Module 4's OSGi shows have no movie length, so imported shows use this length. */
    private volatile int importedShowDurationMinutes = 170;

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
        int imported = number(p, "importedShowDurationMinutes", importedShowDurationMinutes);
        if (imported > 0) {
            importedShowDurationMinutes = imported;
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
    // M2.2 - M2.5: built in the next steps
    // =====================================================================

    @Override
    public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason, boolean blocked) {
        throw new UnsupportedOperationException("M2.2 seat blocking is not built yet in the OSGi bundle.");
    }

    @Override
    public boolean isSeatBlocked(int showId, String seatNo) {
        return false; // M2.2 not built yet: no seat is blocked
    }

    @Override
    public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
        return null; // M2.3 not built yet: Module 4 falls back to the base price when it gets null
    }

    @Override
    public List<String> detectAffectedBookings(int showId) {
        throw new UnsupportedOperationException("M2.4 show changes are not built yet in the OSGi bundle.");
    }

    @Override
    public double calculateHallOccupancyRate(int showId) {
        throw new UnsupportedOperationException("M2.5 occupancy is not built yet in the OSGi bundle.");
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
