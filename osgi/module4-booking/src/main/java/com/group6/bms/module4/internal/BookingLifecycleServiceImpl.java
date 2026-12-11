package com.group6.bms.module4.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module4.BookingLifecycleService;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.service.component.annotations.*;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Private OSGi Declarative Services implementation of Module 4 (Niu Bingkun, 22090512).
 * Demonstrates:
 * - Strict Private-Package encapsulation (not exported in MANIFEST.MF)
 * - Dynamic service registration in the OSGi Service Registry
 * - Live ConfigAdmin reconfiguration via @Modified (PID: com.group6.bms.module4.booking)
 * - OSGi-safe embedded H2 connectivity via org.h2.jdbcx.JdbcDataSource (never DriverManager)
 */
@Component(
        service = BookingLifecycleService.class,
        configurationPid = "com.group6.bms.module4.booking",
        configurationPolicy = ConfigurationPolicy.OPTIONAL,
        immediate = true
)
public class BookingLifecycleServiceImpl implements BookingLifecycleService {

    private static final String SANDBOX_NOTICE = "[SIMULATED / SANDBOX] No real financial transaction occurred.";
    private static final DateTimeFormatter REF_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ReentrantLock bookingLock = new ReentrantLock(true);
    private DataSource dataSource;
    private ScheduledExecutorService scheduler;

    // Live-reconfigurable policy fields managed via OSGi ConfigurationAdmin (@Modified)
    private volatile long holdTtlSeconds = 300L;
    private volatile long tierHighHours = 24L;
    private volatile int tierHighRefundPercent = 80;
    private volatile long tierMidHours = 2L;
    private volatile int tierMidRefundPercent = 50;
    private volatile int tierLowRefundPercent = 0;

    @Activate
    protected void activate(Map<String, Object> properties) {
        applyConfig(properties);

        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:osgi_bms;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        this.dataSource = ds;

        initSchemaAndSeedData();

        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "osgi-module4-hold-expiry");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleWithFixedDelay(this::safeSweep, 5, 5, TimeUnit.SECONDS);
        System.out.println("[OSGi Module 4] Activated BookingLifecycleService (holdTtlSeconds=" + holdTtlSeconds
                + ", refundTiers=" + tierHighRefundPercent + "%/" + tierMidRefundPercent + "%/" + tierLowRefundPercent + "%)");
    }

    @Modified
    protected void modified(Map<String, Object> properties) {
        applyConfig(properties);
        System.out.println("[OSGi Module 4] Hot-reconfigured via ConfigAdmin -> holdTtlSeconds=" + holdTtlSeconds
                + ", refundTiers=" + tierHighRefundPercent + "%/" + tierMidRefundPercent + "%/" + tierLowRefundPercent + "%");
    }

    @Deactivate
    protected void deactivate() {
        if (this.scheduler != null) {
            this.scheduler.shutdownNow();
        }
        System.out.println("[OSGi Module 4] Deactivated BookingLifecycleService (bundle stopped).");
    }

    private void applyConfig(Map<String, Object> props) {
        if (props == null) {
            return;
        }
        long newTtl = parseLong(props.get("holdTtlSeconds"), holdTtlSeconds);
        long newHighH = parseLong(props.get("tierHighHours"), tierHighHours);
        int newHighPct = parseInt(props.get("tierHighRefundPercent"), tierHighRefundPercent);
        long newMidH = parseLong(props.get("tierMidHours"), tierMidHours);
        int newMidPct = parseInt(props.get("tierMidRefundPercent"), tierMidRefundPercent);
        int newLowPct = parseInt(props.get("tierLowRefundPercent"), tierLowRefundPercent);

        if (newTtl >= 1 && newTtl <= 1800) {
            holdTtlSeconds = newTtl;
        }
        if (newHighH >= newMidH && newMidH >= 0) {
            tierHighHours = newHighH;
            tierMidHours = newMidH;
        }
        if (newLowPct >= 0 && newLowPct <= newMidPct && newMidPct <= newHighPct && newHighPct <= 100) {
            tierHighRefundPercent = newHighPct;
            tierMidRefundPercent = newMidPct;
            tierLowRefundPercent = newLowPct;
        }
    }

    private long parseLong(Object val, long fallback) {
        if (val instanceof Number n) return n.longValue();
        if (val instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private int parseInt(Object val, int fallback) {
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private void safeSweep() {
        try {
            expireStaleHolds();
        } catch (Exception ignored) {
            // Keep background sweep resilient during bundle shutdown
        }
    }

    private void initSchemaAndSeedData() {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE IF NOT EXISTS shows (
                        id INT PRIMARY KEY,
                        movie_name VARCHAR(120) NOT NULL,
                        theater_name VARCHAR(120) NOT NULL,
                        show_datetime TIMESTAMP NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS show_seats (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        show_id INT NOT NULL,
                        seat_no VARCHAR(16) NOT NULL,
                        seat_type VARCHAR(16) NOT NULL,
                        price INT NOT NULL,
                        is_available BOOLEAN NOT NULL,
                        is_food_attached BOOLEAN NOT NULL,
                        UNIQUE (show_id, seat_no)
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS seat_holds (
                        hold_token VARCHAR(64) PRIMARY KEY,
                        user_id INT NOT NULL,
                        show_id INT NOT NULL,
                        seat_numbers VARCHAR(255) NOT NULL,
                        seat_subtotal DECIMAL(10,2) NOT NULL,
                        status VARCHAR(20) NOT NULL,
                        created_at TIMESTAMP NOT NULL,
                        expires_at TIMESTAMP NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS concessions (
                        code VARCHAR(40) PRIMARY KEY,
                        name VARCHAR(120) NOT NULL,
                        description VARCHAR(255) NOT NULL,
                        unit_price DECIMAL(10,2) NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS promo_codes (
                        code VARCHAR(40) PRIMARY KEY,
                        description VARCHAR(255) NOT NULL,
                        discount_type VARCHAR(20) NOT NULL,
                        discount_value DECIMAL(10,2) NOT NULL,
                        min_spend DECIMAL(10,2) NOT NULL,
                        requires_combo BOOLEAN NOT NULL,
                        valid_from TIMESTAMP NOT NULL,
                        valid_until TIMESTAMP NOT NULL,
                        max_uses INT NOT NULL,
                        used_count INT NOT NULL,
                        active BOOLEAN NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS booking_orders (
                        booking_reference VARCHAR(40) PRIMARY KEY,
                        hold_token VARCHAR(64) NOT NULL,
                        user_id INT NOT NULL,
                        show_id INT NOT NULL,
                        movie_name VARCHAR(120) NOT NULL,
                        show_datetime TIMESTAMP NOT NULL,
                        seat_numbers VARCHAR(255) NOT NULL,
                        seat_subtotal DECIMAL(10,2) NOT NULL,
                        combo_summary VARCHAR(255) NOT NULL,
                        combo_total DECIMAL(10,2) NOT NULL,
                        food_attached BOOLEAN NOT NULL,
                        promo_code VARCHAR(40),
                        discount_amount DECIMAL(10,2) NOT NULL,
                        total_paid DECIMAL(10,2) NOT NULL,
                        payment_method VARCHAR(20) NOT NULL,
                        payment_reference VARCHAR(64) NOT NULL,
                        qr_payload VARCHAR(512) NOT NULL,
                        status VARCHAR(20) NOT NULL,
                        refund_percent INT,
                        refund_amount DECIMAL(10,2),
                        refund_reference VARCHAR(64),
                        created_at TIMESTAMP NOT NULL
                    )""");

            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM shows")) {
                rs.next();
                if (rs.getInt(1) > 0) {
                    return; // Preserve existing data across bundle hot-restart
                }
            }

            LocalDateTime now = LocalDateTime.now();
            insertShow(conn, 1, "Dune: Part Two", "GSC Mid Valley Megamall", now.plusHours(48).plusMinutes(5));
            insertShow(conn, 2, "Dune: Part Two", "GSC Mid Valley Megamall", now.plusHours(6).plusMinutes(5));
            insertShow(conn, 3, "Interstellar IMAX", "GSC Mid Valley Megamall", now.plusHours(1).plusMinutes(5));

            insertConcession(conn, "COMBO_POPCORN", "Popcorn Regular Combo", "1 Large Caramel Popcorn + 1 Soft Drink", new BigDecimal("15.00"));
            insertConcession(conn, "COMBO_COUPLE", "Couple Sharing Combo", "1 Large Popcorn + 2 Soft Drinks + Nachos", new BigDecimal("28.00"));
            insertConcession(conn, "COMBO_FAMILY", "Family Feast Combo", "2 Large Popcorns + 4 Soft Drinks + 2 Hotdogs", new BigDecimal("48.00"));

            insertPromo(conn, "WELCOME10", "10% off orders >= RM 20", "PERCENTAGE", new BigDecimal("10.00"), new BigDecimal("20.00"), false, now.minusDays(1), now.plusDays(90), 100, 0, true);
            insertPromo(conn, "WEEKEND20", "20% off orders >= RM 40", "PERCENTAGE", new BigDecimal("20.00"), new BigDecimal("40.00"), false, now.minusDays(1), now.plusDays(90), 50, 0, true);
            insertPromo(conn, "COMBO15", "RM 5 off with F&B combo (min RM 15)", "FIXED_AMOUNT", new BigDecimal("5.00"), new BigDecimal("15.00"), true, now.minusDays(1), now.plusDays(90), 100, 0, true);
            insertPromo(conn, "EXPIRED50", "Expired promo (negative test)", "PERCENTAGE", new BigDecimal("50.00"), new BigDecimal("10.00"), false, now.minusDays(30), now.minusDays(1), 100, 0, true);
            insertPromo(conn, "LIMIT0", "Quota exhausted promo (negative test)", "PERCENTAGE", new BigDecimal("15.00"), new BigDecimal("10.00"), false, now.minusDays(1), now.plusDays(30), 1, 1, true);
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to initialise OSGi H2 database", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    private void insertShow(Connection conn, int id, String movie, String theater, LocalDateTime dt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO shows VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, id);
            ps.setString(2, movie);
            ps.setString(3, theater);
            ps.setTimestamp(4, Timestamp.valueOf(dt));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO show_seats (show_id, seat_no, seat_type, price, is_available, is_food_attached) VALUES (?, ?, ?, ?, TRUE, FALSE)")) {
            for (char c = 'A'; c <= 'F'; c++) {
                ps.setInt(1, id);
                ps.setString(2, "1" + c);
                ps.setString(3, "CLASSIC");
                ps.setInt(4, 18);
                ps.addBatch();
            }
            for (char c = 'A'; c <= 'F'; c++) {
                ps.setInt(1, id);
                ps.setString(2, "2" + c);
                ps.setString(3, "PREMIUM");
                ps.setInt(4, 28);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void insertConcession(Connection conn, String code, String name, String desc, BigDecimal price) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO concessions VALUES (?, ?, ?, ?)")) {
            ps.setString(1, code);
            ps.setString(2, name);
            ps.setString(3, desc);
            ps.setBigDecimal(4, price);
            ps.executeUpdate();
        }
    }

    private void insertPromo(Connection conn, String code, String desc, String type, BigDecimal val,
                             BigDecimal minSpend, boolean reqCombo, LocalDateTime from, LocalDateTime until,
                             int maxUses, int usedCount, boolean active) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO promo_codes VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, code);
            ps.setString(2, desc);
            ps.setString(3, type);
            ps.setBigDecimal(4, val);
            ps.setBigDecimal(5, minSpend);
            ps.setBoolean(6, reqCombo);
            ps.setTimestamp(7, Timestamp.valueOf(from));
            ps.setTimestamp(8, Timestamp.valueOf(until));
            ps.setInt(9, maxUses);
            ps.setInt(10, usedCount);
            ps.setBoolean(11, active);
            ps.executeUpdate();
        }
    }

    @Override
    public SeatHoldDto createSeatHold(int userId, int showId, List<String> seatNumbers, Long ttlSecondsOverride) {
        List<String> requested = normaliseSeats(seatNumbers);
        if (requested.isEmpty()) {
            throw new IllegalArgumentException("EMPTY_SEATS: At least one seat number is required.");
        }
        long ttl = holdTtlSeconds;
        if (ttlSecondsOverride != null) {
            if (ttlSecondsOverride < 1 || ttlSecondsOverride > 1800) {
                throw new IllegalArgumentException("INVALID_TTL: ttlSecondsOverride must be between 1 and 1800 seconds.");
            }
            ttl = ttlSecondsOverride;
        }

        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                LocalDateTime now = LocalDateTime.now();
                expireStaleHoldsInternal(conn, now);

                // Verify show exists
                try (PreparedStatement ps = conn.prepareStatement("SELECT id FROM shows WHERE id = ?")) {
                    ps.setInt(1, showId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("SHOW_NOT_FOUND: Show " + showId + " does not exist.");
                        }
                    }
                }

                Set<String> activelyHeld = getActiveHeldSeats(conn, showId, now);
                BigDecimal subtotal = BigDecimal.ZERO;
                List<String> conflicts = new ArrayList<>();

                for (String seatNo : requested) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT price, is_available FROM show_seats WHERE show_id = ? AND seat_no = ? FOR UPDATE")) {
                        ps.setInt(1, showId);
                        ps.setString(2, seatNo);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) {
                                throw new IllegalArgumentException("INVALID_SEAT_NO: Seat " + seatNo + " does not exist for show " + showId);
                            }
                            boolean available = rs.getBoolean("is_available");
                            int price = rs.getInt("price");
                            if (!available || activelyHeld.contains(seatNo)) {
                                conflicts.add(seatNo);
                            }
                            subtotal = subtotal.add(BigDecimal.valueOf(price));
                        }
                    }
                }

                if (!conflicts.isEmpty()) {
                    throw new IllegalStateException("SEAT_CONFLICT: Seats already booked or held: " + String.join(", ", conflicts));
                }

                String token = "HOLD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
                LocalDateTime expiresAt = now.plusSeconds(ttl);
                subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);

                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO seat_holds VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?)")) {
                    ps.setString(1, token);
                    ps.setInt(2, userId);
                    ps.setInt(3, showId);
                    ps.setString(4, String.join(",", requested));
                    ps.setBigDecimal(5, subtotal);
                    ps.setTimestamp(6, Timestamp.valueOf(now));
                    ps.setTimestamp(7, Timestamp.valueOf(expiresAt));
                    ps.executeUpdate();
                }

                conn.commit();
                return new SeatHoldDto(token, userId, showId, requested, subtotal, "ACTIVE", now, expiresAt);
            } catch (Exception ex) {
                conn.rollback();
                if (ex instanceof RuntimeException re) throw re;
                throw new IllegalStateException("Seat hold creation failed", ex);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error creating seat hold", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public SeatHoldDto getSeatHold(String holdToken) {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            LocalDateTime now = LocalDateTime.now();
            expireStaleHoldsInternal(conn, now);
            return loadHold(conn, holdToken);
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error reading hold", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public SeatHoldDto releaseSeatHold(String holdToken) {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            LocalDateTime now = LocalDateTime.now();
            expireStaleHoldsInternal(conn, now);
            SeatHoldDto existing = loadHold(conn, holdToken);
            if ("CONFIRMED".equals(existing.status())) {
                throw new IllegalStateException("HOLD_ALREADY_CONFIRMED: Hold " + holdToken + " is already confirmed.");
            }
            if ("ACTIVE".equals(existing.status())) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE seat_holds SET status = 'RELEASED' WHERE hold_token = ?")) {
                    ps.setString(1, holdToken);
                    ps.executeUpdate();
                }
            }
            return loadHold(conn, holdToken);
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error releasing hold", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public int expireStaleHolds() {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            return expireStaleHoldsInternal(conn, LocalDateTime.now());
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error expiring holds", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public PromoCheckResult validatePromo(String code, BigDecimal subtotal, boolean hasCombo) {
        String cleanCode = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        BigDecimal gross = (subtotal == null ? BigDecimal.ZERO : subtotal).setScale(2, RoundingMode.HALF_UP);
        try (Connection conn = dataSource.getConnection()) {
            return evaluatePromo(conn, cleanCode, gross, hasCombo, LocalDateTime.now());
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error validating promo", ex);
        }
    }

    @Override
    public CheckoutReceipt checkout(String holdToken, String paymentMethod, String paymentDetails,
                                    String promoCode, Map<String, Integer> comboQuantities) {
        String method = paymentMethod == null ? "CARD" : paymentMethod.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("CARD", "FPX", "EWALLET").contains(method)) {
            throw new IllegalArgumentException("INVALID_PAYMENT_METHOD: Supported sandbox methods are CARD, FPX, EWALLET.");
        }

        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                LocalDateTime now = LocalDateTime.now();
                expireStaleHoldsInternal(conn, now);

                SeatHoldDto hold = loadHold(conn, holdToken);
                if (!"ACTIVE".equals(hold.status())) {
                    throw new IllegalStateException("HOLD_NOT_ACTIVE: Hold " + holdToken + " has status " + hold.status());
                }

                // Compute F&B combo bundle total (M4.5)
                BigDecimal comboTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                List<String> comboParts = new ArrayList<>();
                boolean hasCombo = false;
                if (comboQuantities != null) {
                    for (Map.Entry<String, Integer> entry : comboQuantities.entrySet()) {
                        if (entry.getKey() == null || entry.getKey().isBlank()) {
                            throw new IllegalArgumentException("INVALID_COMBO: Combo code must not be blank.");
                        }
                        int qty = entry.getValue() == null ? 0 : entry.getValue();
                        if (qty < 1) {
                            throw new IllegalArgumentException("INVALID_COMBO_QTY: Combo quantity must be at least 1 for " + entry.getKey());
                        }
                        String comboCode = entry.getKey().trim().toUpperCase(Locale.ROOT);
                        try (PreparedStatement ps = conn.prepareStatement("SELECT unit_price FROM concessions WHERE code = ?")) {
                            ps.setString(1, comboCode);
                            try (ResultSet rs = ps.executeQuery()) {
                                if (!rs.next()) {
                                    throw new IllegalArgumentException("COMBO_NOT_FOUND: Unknown combo " + comboCode);
                                }
                                BigDecimal unitPrice = rs.getBigDecimal("unit_price");
                                comboTotal = comboTotal.add(unitPrice.multiply(BigDecimal.valueOf(qty)));
                                comboParts.add(comboCode + " x" + qty);
                                hasCombo = true;
                            }
                        }
                    }
                }
                comboTotal = comboTotal.setScale(2, RoundingMode.HALF_UP);
                String comboSummary = hasCombo ? String.join(", ", comboParts) : "None";
                BigDecimal gross = hold.seatSubtotal().add(comboTotal).setScale(2, RoundingMode.HALF_UP);

                // Validate promo code if supplied (M4.2)
                String appliedPromo = null;
                BigDecimal discount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                if (promoCode != null && !promoCode.isBlank()) {
                    PromoCheckResult pr = evaluatePromo(conn, promoCode.trim().toUpperCase(Locale.ROOT), gross, hasCombo, now);
                    if (!pr.valid()) {
                        throw new IllegalArgumentException(pr.errorCode() + ": " + pr.message());
                    }
                    appliedPromo = pr.code();
                    discount = pr.discountAmount();
                }

                BigDecimal totalPaid = gross.subtract(discount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

                // Simulated sandbox payment gateway (M4.3)
                String details = paymentDetails == null ? "" : paymentDetails.trim();
                if (details.endsWith("0000") || details.toUpperCase(Locale.ROOT).contains("DECLINE")) {
                    throw new IllegalStateException("SIMULATED_PAYMENT_DECLINED: " + SANDBOX_NOTICE
                            + " Sandbox payment via " + method + " declined. Hold " + holdToken + " remains ACTIVE.");
                }

                // Fetch show details
                String movieName;
                LocalDateTime showDateTime;
                try (PreparedStatement ps = conn.prepareStatement("SELECT movie_name, show_datetime FROM shows WHERE id = ?")) {
                    ps.setInt(1, hold.showId());
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        movieName = rs.getString("movie_name");
                        showDateTime = rs.getTimestamp("show_datetime").toLocalDateTime();
                    }
                }

                // Mark ShowSeats booked and update is_food_attached flag (M4.5)
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE show_seats SET is_available = FALSE, is_food_attached = ? WHERE show_id = ? AND seat_no = ?")) {
                    for (String seatNo : hold.seatNumbers()) {
                        ps.setBoolean(1, hasCombo);
                        ps.setInt(2, hold.showId());
                        ps.setString(3, seatNo);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                if (appliedPromo != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE promo_codes SET used_count = used_count + 1 WHERE code = ?")) {
                        ps.setString(1, appliedPromo);
                        ps.executeUpdate();
                    }
                }

                try (PreparedStatement ps = conn.prepareStatement("UPDATE seat_holds SET status = 'CONFIRMED' WHERE hold_token = ?")) {
                    ps.setString(1, holdToken);
                    ps.executeUpdate();
                }

                String bookingRef = "BMS-OSGI-" + now.format(REF_FMT) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.ROOT);
                String paymentRef = "SIM-" + method + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
                String qrPayload = String.format(
                        "BOOKMYSHOW-OSGI-ETICKET|REF=%s|SHOW=%d|MOVIE=%s|SEATS=%s|COMBO=%s|PAID=RM%s|METHOD=%s|SANDBOX=TRUE",
                        bookingRef, hold.showId(), movieName, String.join(",", hold.seatNumbers()),
                        comboSummary, totalPaid.toPlainString(), method);

                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO booking_orders (booking_reference, hold_token, user_id, show_id, movie_name, show_datetime, " +
                        "seat_numbers, seat_subtotal, combo_summary, combo_total, food_attached, promo_code, discount_amount, " +
                        "total_paid, payment_method, payment_reference, qr_payload, status, created_at) " +
                        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'CONFIRMED',?)")) {
                    ps.setString(1, bookingRef);
                    ps.setString(2, holdToken);
                    ps.setInt(3, hold.userId());
                    ps.setInt(4, hold.showId());
                    ps.setString(5, movieName);
                    ps.setTimestamp(6, Timestamp.valueOf(showDateTime));
                    ps.setString(7, String.join(",", hold.seatNumbers()));
                    ps.setBigDecimal(8, hold.seatSubtotal());
                    ps.setString(9, comboSummary);
                    ps.setBigDecimal(10, comboTotal);
                    ps.setBoolean(11, hasCombo);
                    ps.setString(12, appliedPromo);
                    ps.setBigDecimal(13, discount);
                    ps.setBigDecimal(14, totalPaid);
                    ps.setString(15, method);
                    ps.setString(16, paymentRef);
                    ps.setString(17, qrPayload);
                    ps.setTimestamp(18, Timestamp.valueOf(now));
                    ps.executeUpdate();
                }

                conn.commit();
                return new CheckoutReceipt(bookingRef, holdToken, hold.userId(), hold.showId(), movieName,
                        hold.seatNumbers(), hold.seatSubtotal(), comboSummary, comboTotal, hasCombo,
                        appliedPromo, discount, totalPaid, method, paymentRef, SANDBOX_NOTICE, qrPayload, "CONFIRMED");
            } catch (Exception ex) {
                conn.rollback();
                if (ex instanceof RuntimeException re) throw re;
                throw new IllegalStateException("OSGi checkout failed", ex);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error during checkout", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public CancelReceipt cancelBooking(String bookingReference, String reason) {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int showId;
                LocalDateTime showDt;
                String seatsCsv;
                BigDecimal totalPaid;
                String status;

                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT show_id, show_datetime, seat_numbers, total_paid, status FROM booking_orders WHERE booking_reference = ? FOR UPDATE")) {
                    ps.setString(1, bookingReference);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("BOOKING_NOT_FOUND: Booking " + bookingReference + " not found.");
                        }
                        showId = rs.getInt("show_id");
                        showDt = rs.getTimestamp("show_datetime").toLocalDateTime();
                        seatsCsv = rs.getString("seat_numbers");
                        totalPaid = rs.getBigDecimal("total_paid").setScale(2, RoundingMode.HALF_UP);
                        status = rs.getString("status");
                    }
                }

                if ("CANCELLED".equals(status)) {
                    throw new IllegalStateException("BOOKING_ALREADY_CANCELLED: Booking " + bookingReference + " already cancelled.");
                }

                LocalDateTime now = LocalDateTime.now();
                long mins = Duration.between(now, showDt).toMinutes();
                long hours = Math.max(0, mins / 60);

                int refundPct;
                String tierLabel;
                if (mins >= tierHighHours * 60) {
                    refundPct = tierHighRefundPercent;
                    tierLabel = ">=" + tierHighHours + "h (" + refundPct + "% refund)";
                } else if (mins >= tierMidHours * 60) {
                    refundPct = tierMidRefundPercent;
                    tierLabel = tierMidHours + "-" + tierHighHours + "h (" + refundPct + "% refund)";
                } else {
                    refundPct = tierLowRefundPercent;
                    tierLabel = "<" + tierMidHours + "h (" + refundPct + "% refund)";
                }

                BigDecimal refundAmount = totalPaid.multiply(BigDecimal.valueOf(refundPct))
                        .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                String refundRef = "REFUND-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
                List<String> seats = Arrays.stream(seatsCsv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();

                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE show_seats SET is_available = TRUE, is_food_attached = FALSE WHERE show_id = ? AND seat_no = ?")) {
                    for (String seat : seats) {
                        ps.setInt(1, showId);
                        ps.setString(2, seat);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE booking_orders SET status = 'CANCELLED', refund_percent = ?, refund_amount = ?, refund_reference = ? WHERE booking_reference = ?")) {
                    ps.setInt(1, refundPct);
                    ps.setBigDecimal(2, refundAmount);
                    ps.setString(3, refundRef);
                    ps.setString(4, bookingReference);
                    ps.executeUpdate();
                }

                conn.commit();
                return new CancelReceipt(bookingReference, "CANCELLED", hours, tierLabel,
                        refundPct, totalPaid, refundAmount, refundRef, seats, true);
            } catch (Exception ex) {
                conn.rollback();
                if (ex instanceof RuntimeException re) throw re;
                throw new IllegalStateException("Cancellation failed", ex);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Database error cancelling booking", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public List<ShowInfo> listShows() {
        bookingLock.lock();
        try (Connection conn = dataSource.getConnection()) {
            LocalDateTime now = LocalDateTime.now();
            expireStaleHoldsInternal(conn, now);
            List<ShowInfo> shows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT id, movie_name, theater_name, show_datetime FROM shows ORDER BY id");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int showId = rs.getInt("id");
                    LocalDateTime dt = rs.getTimestamp("show_datetime").toLocalDateTime();
                    long hours = Math.max(0, Duration.between(now, dt).toMinutes() / 60);
                    Set<String> held = getActiveHeldSeats(conn, showId, now);
                    List<SeatInfo> seats = new ArrayList<>();
                    try (PreparedStatement sp = conn.prepareStatement(
                            "SELECT seat_no, seat_type, price, is_available, is_food_attached FROM show_seats WHERE show_id = ? ORDER BY seat_no")) {
                        sp.setInt(1, showId);
                        try (ResultSet srs = sp.executeQuery()) {
                            while (srs.next()) {
                                String seatNo = srs.getString("seat_no");
                                boolean avail = srs.getBoolean("is_available");
                                seats.add(new SeatInfo(seatNo, srs.getString("seat_type"), srs.getInt("price"),
                                        avail, avail && held.contains(seatNo), srs.getBoolean("is_food_attached")));
                            }
                        }
                    }
                    shows.add(new ShowInfo(showId, rs.getString("movie_name"), rs.getString("theater_name"), dt, hours, seats));
                }
            }
            return shows;
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to list OSGi shows", ex);
        } finally {
            bookingLock.unlock();
        }
    }

    @Override
    public List<ConcessionDto> listConcessions() {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT code, name, description, unit_price FROM concessions ORDER BY unit_price");
             ResultSet rs = ps.executeQuery()) {
            List<ConcessionDto> list = new ArrayList<>();
            while (rs.next()) {
                list.add(new ConcessionDto(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4)));
            }
            return list;
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to list concessions", ex);
        }
    }

    @Override
    public List<CheckoutReceipt> listBookings() {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM booking_orders ORDER BY created_at DESC");
             ResultSet rs = ps.executeQuery()) {
            List<CheckoutReceipt> list = new ArrayList<>();
            while (rs.next()) {
                List<String> seats = Arrays.stream(rs.getString("seat_numbers").split(",")).map(String::trim).toList();
                list.add(new CheckoutReceipt(
                        rs.getString("booking_reference"),
                        rs.getString("hold_token"),
                        rs.getInt("user_id"),
                        rs.getInt("show_id"),
                        rs.getString("movie_name"),
                        seats,
                        rs.getBigDecimal("seat_subtotal"),
                        rs.getString("combo_summary"),
                        rs.getBigDecimal("combo_total"),
                        rs.getBoolean("food_attached"),
                        rs.getString("promo_code"),
                        rs.getBigDecimal("discount_amount"),
                        rs.getBigDecimal("total_paid"),
                        rs.getString("payment_method"),
                        rs.getString("payment_reference"),
                        SANDBOX_NOTICE,
                        rs.getString("qr_payload"),
                        rs.getString("status")));
            }
            return list;
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to list bookings", ex);
        }
    }

    @Override
    public PolicySnapshot getPolicy() {
        return new PolicySnapshot(holdTtlSeconds, tierHighHours, tierHighRefundPercent,
                tierMidHours, tierMidRefundPercent, tierLowRefundPercent);
    }

    private int expireStaleHoldsInternal(Connection conn, LocalDateTime now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE seat_holds SET status = 'EXPIRED' WHERE status = 'ACTIVE' AND expires_at <= ?")) {
            ps.setTimestamp(1, Timestamp.valueOf(now));
            return ps.executeUpdate();
        }
    }

    private Set<String> getActiveHeldSeats(Connection conn, int showId, LocalDateTime now) throws SQLException {
        Set<String> held = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT seat_numbers FROM seat_holds WHERE show_id = ? AND status = 'ACTIVE' AND expires_at > ?")) {
            ps.setInt(1, showId);
            ps.setTimestamp(2, Timestamp.valueOf(now));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    for (String s : rs.getString("seat_numbers").split(",")) {
                        if (!s.isBlank()) held.add(s.trim());
                    }
                }
            }
        }
        return held;
    }

    private SeatHoldDto loadHold(Connection conn, String holdToken) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM seat_holds WHERE hold_token = ?")) {
            ps.setString(1, holdToken);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("HOLD_NOT_FOUND: Hold token " + holdToken + " does not exist.");
                }
                List<String> seats = Arrays.stream(rs.getString("seat_numbers").split(",")).map(String::trim).toList();
                return new SeatHoldDto(
                        rs.getString("hold_token"),
                        rs.getInt("user_id"),
                        rs.getInt("show_id"),
                        seats,
                        rs.getBigDecimal("seat_subtotal"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("expires_at").toLocalDateTime());
            }
        }
    }

    private PromoCheckResult evaluatePromo(Connection conn, String code, BigDecimal subtotal, boolean hasCombo, LocalDateTime now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM promo_codes WHERE UPPER(code) = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return new PromoCheckResult(code, false, "PROMO_NOT_FOUND", "Promo code not found.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                if (!rs.getBoolean("active")) {
                    return new PromoCheckResult(code, false, "PROMO_INACTIVE", "Promo code is disabled.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                LocalDateTime from = rs.getTimestamp("valid_from").toLocalDateTime();
                LocalDateTime until = rs.getTimestamp("valid_until").toLocalDateTime();
                if (now.isBefore(from) || now.isAfter(until)) {
                    return new PromoCheckResult(code, false, "PROMO_EXPIRED", "Promo code has expired.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                if (rs.getInt("used_count") >= rs.getInt("max_uses")) {
                    return new PromoCheckResult(code, false, "PROMO_QUOTA_EXHAUSTED", "Promo code usage quota exhausted.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                if (rs.getBoolean("requires_combo") && !hasCombo) {
                    return new PromoCheckResult(code, false, "COMBO_REQUIRED", "Promo code requires an F&B combo.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                BigDecimal minSpend = rs.getBigDecimal("min_spend");
                if (subtotal.compareTo(minSpend) < 0) {
                    return new PromoCheckResult(code, false, "MIN_SPEND_NOT_MET", "Minimum spend RM " + minSpend + " required.", subtotal, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), subtotal);
                }
                String type = rs.getString("discount_type");
                BigDecimal val = rs.getBigDecimal("discount_value");
                BigDecimal discount = "PERCENTAGE".equals(type)
                        ? subtotal.multiply(val).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                        : val.setScale(2, RoundingMode.HALF_UP);
                discount = discount.min(subtotal).setScale(2, RoundingMode.HALF_UP);
                return new PromoCheckResult(rs.getString("code"), true, null, "Promo applied: " + rs.getString("description"),
                        subtotal, discount, subtotal.subtract(discount).setScale(2, RoundingMode.HALF_UP));
            }
        }
    }

    private List<String> normaliseSeats(List<String> raw) {
        if (raw == null) return List.of();
        return raw.stream().filter(Objects::nonNull).map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty()).distinct().sorted().toList();
    }
}
