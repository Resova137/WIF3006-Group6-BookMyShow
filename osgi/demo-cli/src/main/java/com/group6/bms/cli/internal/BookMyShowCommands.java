package com.group6.bms.cli.internal;

import com.group6.bms.api.dto.BookingModels.*;
import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.api.module4.BookingLifecycleService;
import org.osgi.framework.ServiceReference;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.*;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;

/**
 * Dynamic OSGi service consumer exposing Apache Felix Gogo shell commands under scope "bms".
 * Demonstrates runtime hot-plugging (OPTIONAL + DYNAMIC + GREEDY @Reference on volatile field)
 * and live ConfigurationAdmin reconfiguration via two-argument getConfiguration(pid, "?").
 */
@Component(
        service = BookMyShowCommands.class,
        immediate = true,
        property = {
                "osgi.command.scope=bms",
                "osgi.command.function=status",
                "osgi.command.function=shows",
                "osgi.command.function=hold",
                "osgi.command.function=release",
                "osgi.command.function=promo",
                "osgi.command.function=checkout",
                "osgi.command.function=cancel",
                "osgi.command.function=demo",
                "osgi.command.function=reconfig",
                "osgi.command.function=search",
                "osgi.command.function=review",
                "osgi.command.function=recommend",
                "osgi.command.function=watch",
                "osgi.command.function=unwatch",
                "osgi.command.function=alerts",
                "osgi.command.function=age",
                "osgi.command.function=clock"
        }
)
public class BookMyShowCommands {

    private static final String MODULE4_PID = "com.group6.bms.module4.booking";
    private static final String MODULE1_PID = "com.group6.bms.module1.discovery";

    @Reference(
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile BookingLifecycleService bookingService;

    @Reference(
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile MovieDiscoveryService movieDiscovery;

    /** Same service as above; bms:clock reads its properties to see when a new clock setting has been applied. */
    @Reference(
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile ServiceReference<MovieDiscoveryService> movieDiscoveryRef;

    @Reference(
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY
    )
    private volatile ConfigurationAdmin configAdmin;

    @Activate
    protected void activate() {
        System.out.println("[OSGi Demo CLI] Gogo commands registered under scope 'bms' (bms:status, bms:shows, bms:hold, bms:release, bms:promo, bms:checkout, bms:cancel, bms:demo, bms:reconfig)");
        System.out.println("[OSGi Demo CLI] Module 1 commands: bms:search, bms:review, bms:recommend, bms:watch, bms:unwatch, bms:alerts, bms:age, bms:clock");
    }

    public String status() {
        BookingLifecycleService svc = this.bookingService;
        if (svc == null) {
            return "[DEGRADED] Module 4 BookingLifecycleService is currently UNAVAILABLE (bundle stopped). Container remains healthy.";
        }
        PolicySnapshot p = svc.getPolicy();
        return String.format(
                "[ONLINE] Module 4 BookingLifecycleService BOUND | holdTtlSeconds=%ds | Refund tiers: >=%dh=%d%%, %d-%dh=%d%%, <%dh=%d%% | ConfigAdmin=%s",
                p.holdTtlSeconds(), p.tierHighHours(), p.tierHighRefundPercent(),
                p.tierMidHours(), p.tierHighHours(), p.tierMidRefundPercent(),
                p.tierMidHours(), p.tierLowRefundPercent(),
                (configAdmin != null ? "BOUND" : "UNAVAILABLE"));
    }

    public void shows() {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        for (ShowInfo show : svc.listShows()) {
            long avail = show.seats().stream().filter(s -> s.available() && !s.held()).count();
            long held = show.seats().stream().filter(SeatInfo::held).count();
            long booked = show.seats().stream().filter(s -> !s.available()).count();
            long food = show.seats().stream().filter(SeatInfo::foodAttached).count();
            System.out.printf("Show #%d | %s @ %s (+%dh) | Available=%d Held=%d Booked=%d FoodAttached=%d%n",
                    show.showId(), show.movieName(), show.theaterName(), show.hoursUntilShow(),
                    avail, held, booked, food);
        }
    }

    public void hold(int showId, String seatsCsv) {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        try {
            List<String> seats = Arrays.stream(seatsCsv.split(",")).map(String::trim).toList();
            SeatHoldDto dto = svc.createSeatHold(1, showId, seats, null);
            System.out.printf("[M4.1 HOLD] Token=%s | Show=#%d | Seats=%s | Subtotal=RM %s | Status=%s | Expires=%s%n",
                    dto.holdToken(), dto.showId(), dto.seatNumbers(), dto.seatSubtotal(), dto.status(), dto.expiresAt());
        } catch (Exception ex) {
            System.out.println("[M4.1 HOLD REJECTED] " + ex.getMessage());
        }
    }

    public void release(String holdToken) {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        try {
            SeatHoldDto dto = svc.releaseSeatHold(holdToken);
            System.out.printf("[M4.1 RELEASE] Token=%s | Status=%s%n", dto.holdToken(), dto.status());
        } catch (Exception ex) {
            System.out.println("[M4.1 RELEASE ERROR] " + ex.getMessage());
        }
    }

    public void promo(String code, double subtotal, boolean hasCombo) {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        PromoCheckResult res = svc.validatePromo(code, BigDecimal.valueOf(subtotal), hasCombo);
        System.out.printf("[M4.2 PROMO] Code=%s | Valid=%s | Error=%s | Discount=RM %s | Net=RM %s | %s%n",
                res.code(), res.valid(), res.errorCode(), res.discountAmount(), res.netPayable(), res.message());
    }

    public void checkout(String holdToken, String method, String paymentDetails, String promoCode, String comboCode) {
        checkout(holdToken, method, paymentDetails, promoCode, comboCode, 0);
    }

    public void checkout(String holdToken, String method, String paymentDetails, String promoCode, String comboCode, int pointsToRedeem) {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        try {
            Map<String, Integer> combos = (comboCode == null || comboCode.isBlank() || "NONE".equalsIgnoreCase(comboCode))
                    ? Map.of()
                    : Map.of(comboCode.trim(), 1);
            String promo = ("NONE".equalsIgnoreCase(promoCode)) ? null : promoCode;
            CheckoutReceipt r = svc.checkout(holdToken, method, paymentDetails, promo, combos, pointsToRedeem);
            System.out.printf("[M4.3/M4.5 CHECKOUT] Ref=%s | Seats=%s | Combo=%s (foodAttached=%s) | Promo=%s | Points=%d (-RM %s) | TotalDiscount=-RM %s | Paid=RM %s via %s (%s)%n",
                    r.bookingReference(), r.seatNumbers(), r.comboSummary(), r.foodAttached(),
                    r.promoCode(), r.pointsRedeemed(), r.loyaltyDiscountAmount(), r.discountAmount(),
                    r.totalPaid(), r.paymentMethod(), r.paymentReference());
            System.out.println("  QR Payload: " + r.qrPayload());
            System.out.println("  Notice: " + r.sandboxNotice());
        } catch (Exception ex) {
            System.out.println("[M4.3 CHECKOUT FAILED] " + ex.getMessage());
        }
    }

    public void cancel(String bookingRef) {
        cancel(bookingRef, false);
    }

    public void cancel(String bookingRef, boolean cinemaInitiated) {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        try {
            CancelReceipt r = svc.cancelBooking(bookingRef, "Cancelled via OSGi Gogo CLI", cinemaInitiated);
            System.out.printf("[M4.4 CANCEL] Ref=%s | CinemaInitiated=%s | Tier=%s | Basis=RM %s | Refund=RM %s (%s) | Released=%s (foodFlagReset=%s)%n",
                    r.bookingReference(), r.cinemaInitiated(), r.refundTierLabel(), r.totalPaidBasis(), r.refundAmount(),
                    r.refundReference(), r.releasedSeats(), r.foodFlagReset());
        } catch (Exception ex) {
            System.out.println("[M4.4 CANCEL ERROR] " + ex.getMessage());
        }
    }

    public void reconfig(long holdTtlSeconds, int tierHighPct, int tierMidPct) {
        if (holdTtlSeconds < 1 || holdTtlSeconds > 1800) {
            System.out.println("[CONFIG ERROR] holdTtlSeconds must be between 1 and 1800.");
            return;
        }
        if (tierMidPct < 0 || tierHighPct > 100 || tierMidPct > tierHighPct) {
            System.out.println("[CONFIG ERROR] Refund tiers must satisfy 0 <= tierMidPct <= tierHighPct <= 100.");
            return;
        }
        ConfigurationAdmin ca = this.configAdmin;
        if (ca == null) {
            System.out.println("[CONFIG ERROR] OSGi ConfigurationAdmin service is unavailable.");
            return;
        }
        try {
            // Mandatory 2-arg getConfiguration(pid, "?") so location is wildcarded and module4-booking receives @Modified!
            Configuration cfg = ca.getConfiguration(MODULE4_PID, "?");
            Dictionary<String, Object> props = new Hashtable<>();
            props.put("holdTtlSeconds", holdTtlSeconds);
            props.put("tierHighRefundPercent", tierHighPct);
            props.put("tierMidRefundPercent", tierMidPct);
            cfg.update(props);
            long deadline = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < deadline) {
                BookingLifecycleService svc = this.bookingService;
                if (svc != null && svc.getPolicy().holdTtlSeconds() == holdTtlSeconds
                        && svc.getPolicy().tierHighRefundPercent() == tierHighPct
                        && svc.getPolicy().tierMidRefundPercent() == tierMidPct) {
                    break;
                }
                Thread.sleep(30);
            }
            System.out.printf("[CONFIGADMIN] Updated PID %s -> holdTtlSeconds=%d, tierHighRefundPercent=%d%%, tierMidRefundPercent=%d%%%n",
                    MODULE4_PID, holdTtlSeconds, tierHighPct, tierMidPct);
        } catch (Exception ex) {
            System.out.println("[CONFIG ERROR] " + ex.getMessage());
        }
    }

    public void demo() {
        BookingLifecycleService svc = requireService();
        if (svc == null) return;
        System.out.println("=== BookMyShow Extended OSGi Module 4 End-to-End Demo (M4.1 - M4.5) ===");
        System.out.println(status());
        shows();
        SeatHoldDto hold = svc.createSeatHold(1, 1, List.of("2E", "2F"), null);
        System.out.printf("1) [M4.1] Acquired Seat Hold %s for seats %s (Subtotal RM %s)%n",
                hold.holdToken(), hold.seatNumbers(), hold.seatSubtotal());

        PromoCheckResult neg = svc.validatePromo("EXPIRED50", new BigDecimal("84.00"), true);
        System.out.printf("2) [M4.2 Neg] EXPIRED50 -> valid=%s errorCode=%s%n", neg.valid(), neg.errorCode());
        PromoCheckResult pos = svc.validatePromo("COMBO15", new BigDecimal("84.00"), true);
        System.out.printf("3) [M4.2 Pos] COMBO15 -> valid=%s discount=RM %s net=RM %s%n", pos.valid(), pos.discountAmount(), pos.netPayable());

        CheckoutReceipt receipt = svc.checkout(hold.holdToken(), "FPX", "FPX-MBB-7788", "COMBO15", Map.of("COMBO_COUPLE", 1));
        System.out.printf("4) [M4.3 + M4.5] Confirmed %s | Seats=%s | Combo=%s | ShowSeat.isFoodAttached=%s | TotalPaid=RM %s%n",
                receipt.bookingReference(), receipt.seatNumbers(), receipt.comboSummary(), receipt.foodAttached(), receipt.totalPaid());
        System.out.println("   QR Receipt: " + receipt.qrPayload());

        CancelReceipt cancel = svc.cancelBooking(receipt.bookingReference(), "Live OSGi demo cancellation");
        System.out.printf("5) [M4.4] Cancelled %s | Tier=%s | Basis=RM %s -> Refund=RM %s | Released=%s (foodAttached reset=%s)%n",
                cancel.bookingReference(), cancel.refundTierLabel(), cancel.totalPaidBasis(), cancel.refundAmount(),
                cancel.releasedSeats(), cancel.foodFlagReset());
        System.out.println("=== OSGi Module 4 Demo Complete ===");
    }

    // ---------------------------------------------------------------- Module 1

    /** M1.1, for example: bms:search scifiction english 8 now_showing. Use "any" to leave a filter out. */
    public void search(String genre, String language, String minRating, String releaseStatus) {
        module1("M1.1 SEARCH", svc -> {
            Double rating;
            try {
                rating = filter(minRating) == null ? null : Double.valueOf(minRating.trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("INVALID_FILTER: minRating must be a number or 'any'.");
            }
            Map<String, Object> found = svc.searchAndRank(filter(genre), filter(language), rating, filter(releaseStatus));
            System.out.printf("[M1.1 SEARCH] Result=%s | Relaxed filters=%s%n", found.get("result"), found.get("relaxedFilters"));
            for (Object movie : (List<?>) found.get("movies")) {
                Map<?, ?> m = (Map<?, ?>) movie;
                System.out.println(movieLine(m) + (m.containsKey("matchScore")
                        ? " | Match=" + m.get("matchScore") + " Missed=" + m.get("missedFilters") : ""));
            }
        });
    }

    /** M1.1 with no filters: every movie that has not ended, best rated first. */
    public void search() {
        search("any", "any", "any", "any");
    }

    private static String filter(String value) {
        return value == null || value.isBlank() || "any".equalsIgnoreCase(value.trim()) ? null : value;
    }

    private static String movieLine(Map<?, ?> m) {
        return String.format("  #%s %s | %s %s | Rating=%s | Age=%s | %s", m.get("movieId"), m.get("movieName"),
                m.get("genre"), m.get("language"), m.get("rating"), m.get("ageRating"), m.get("releaseStatus"));
    }

    /** M1.2, for example: bms:review 1 2 10 "Great movie". */
    public void review(int userId, int movieId, int score, String comment) {
        module1("M1.2 REVIEW", svc -> {
            Map<String, Object> r = svc.submitVerifiedReview(userId, movieId, score, comment);
            System.out.printf("[M1.2 REVIEW] Accepted for %s | Score=%s | Rating %s -> %s (%s review(s))%n",
                    r.get("movieName"), r.get("score"), r.get("oldRating"), r.get("newRating"), r.get("reviewCount"));
        });
    }

    /** M1.3 */
    public void recommend(int userId) {
        module1("M1.3 RECOMMEND", svc -> {
            List<Map<String, Object>> movies = svc.recommendMovies(userId, 5);
            System.out.printf("[M1.3 RECOMMEND] %d movie(s) for user %d%n", movies.size(), userId);
            for (Map<String, Object> m : movies) {
                System.out.printf("%s | Score=%s | %s%s%n", movieLine(m), m.get("score"), m.get("reason"),
                        Boolean.TRUE.equals(m.get("guardianRequired")) ? " | Guardian required" : "");
            }
        });
    }

    /** M1.4 Save a movie, to be alerted when it starts showing. */
    public void watch(int userId, int movieId) {
        module1("M1.4 WATCHLIST", svc -> System.out.println("[M1.4 WATCHLIST] " + svc.manageWatchlist(userId, movieId, true)));
    }

    public void unwatch(int userId, int movieId) {
        module1("M1.4 WATCHLIST", svc -> System.out.println("[M1.4 WATCHLIST] " + svc.manageWatchlist(userId, movieId, false)));
    }

    /** M1.4 Staff check. The staff user ID is only needed once Module 5 is running. */
    public void alerts() {
        sendAlerts(null);
    }

    public void alerts(int staffUserId) {
        sendAlerts(staffUserId);
    }

    private void sendAlerts(Integer staffUserId) {
        module1("M1.4 ALERTS", svc -> System.out.println("[M1.4 ALERTS] " + svc.sendNowShowingAlerts(staffUserId)));
    }

    /** M1.5 */
    public void age(int userId, int movieId) {
        module1("M1.5 AGE CHECK", svc -> {
            Map<String, Object> r = svc.checkAgeEligibility(userId, movieId);
            System.out.printf("[M1.5 AGE CHECK] %s (%s) | Movie rated %s | %s%n",
                    r.get("decision"), r.get("reasonCode"), r.get("ageRating"), r.get("reason"));
        });
    }

    /** Demo only: sets how many hours Module 1's clock runs ahead of real time (0 = real time). */
    public void clock(long hoursAhead) {
        ConfigurationAdmin ca = this.configAdmin;
        if (ca == null) {
            System.out.println("[CONFIG ERROR] OSGi ConfigurationAdmin service is unavailable.");
            return;
        }
        try {
            Dictionary<String, Object> props = new Hashtable<>();
            props.put("clockOffsetHours", hoursAhead);
            ca.getConfiguration(MODULE1_PID, "?").update(props);
            // ConfigAdmin applies the change in the background, so wait for it.
            long deadline = System.currentTimeMillis() + 3000;
            while (!clockIsSetTo(hoursAhead)) {
                if (System.currentTimeMillis() > deadline) {
                    System.out.println("[CONFIG ERROR] Saved, but Module 1 has not applied it. Is its bundle running?");
                    return;
                }
                Thread.sleep(30);
            }
            System.out.printf("[M1 CLOCK] Module 1 now runs %d hour(s) ahead of real time. Module 4 is not affected.%n", hoursAhead);
        } catch (Exception ex) {
            System.out.println("[CONFIG ERROR] " + ex.getMessage());
        }
    }

    private boolean clockIsSetTo(long hoursAhead) {
        ServiceReference<MovieDiscoveryService> ref = this.movieDiscoveryRef;
        return ref != null && Long.valueOf(hoursAhead).equals(ref.getProperty("clockOffsetHours"));
    }

    /** Runs a Module 1 command and prints a clear message if the bundle is stopped or the request is rejected. */
    private void module1(String label, Consumer<MovieDiscoveryService> command) {
        MovieDiscoveryService svc = this.movieDiscovery;
        if (svc == null) {
            System.out.println("[DEGRADED] Module 1 MovieDiscoveryService is currently UNAVAILABLE (bundle stopped).");
            return;
        }
        try {
            command.accept(svc);
        } catch (RuntimeException ex) {
            System.out.println("[" + label + " REJECTED] " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- Module 4

    private BookingLifecycleService requireService() {
        BookingLifecycleService svc = this.bookingService;
        if (svc == null) {
            System.out.println("[DEGRADED] Module 4 BookingLifecycleService is currently UNAVAILABLE (bundle stopped).");
        }
        return svc;
    }
}
