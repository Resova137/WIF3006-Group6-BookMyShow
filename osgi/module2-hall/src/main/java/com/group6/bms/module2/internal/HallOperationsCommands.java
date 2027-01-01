// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.group6.bms.module2.internal;

import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;

/**
 * Apache Felix Gogo shell commands for Module 2, under scope "m2" (the OSGi version of the Spring Boot demo page).
 * Type "m2:help" in the Felix shell for the list.
 *
 * Uses Module 2 only through the HallAdminOperations service (OPTIONAL + DYNAMIC + GREEDY reference),
 * so if Module 2's service goes away the commands say so instead of crashing.
 * Times are typed as 2027-01-09T20:00 and dates as 2027-01-09 (or "today").
 */
@Component(
        service = HallOperationsCommands.class,
        immediate = true,
        property = {
                "osgi.command.scope=m2",
                "osgi.command.function=help",
                "osgi.command.function=status",
                "osgi.command.function=halls",
                "osgi.command.function=schedule",
                "osgi.command.function=check",
                "osgi.command.function=addshow",
                "osgi.command.function=seatmap",
                "osgi.command.function=block",
                "osgi.command.function=unblock",
                "osgi.command.function=blocks",
                "osgi.command.function=price",
                "osgi.command.function=rules",
                "osgi.command.function=affected",
                "osgi.command.function=cancel",
                "osgi.command.function=reschedule",
                "osgi.command.function=changes",
                "osgi.command.function=occupancy",
                "osgi.command.function=utilisation",
                "osgi.command.function=reconfig"
        }
)
public class HallOperationsCommands {

    private volatile HallAdminOperations hall;
    private volatile ConfigurationAdmin configAdmin;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindHall")
    protected void bindHall(HallAdminOperations service) {
        this.hall = service;
    }

    protected void unbindHall(HallAdminOperations service) {
        if (this.hall == service) {
            this.hall = null;
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unbindConfigAdmin")
    protected void bindConfigAdmin(ConfigurationAdmin service) {
        this.configAdmin = service;
    }

    protected void unbindConfigAdmin(ConfigurationAdmin service) {
        if (this.configAdmin == service) {
            this.configAdmin = null;
        }
    }

    @Activate
    protected void activate() {
        System.out.println("[OSGi Module 2] Gogo commands registered under scope 'm2' (type m2:help)");
    }

    // ---------------------------------------------------------------- general

    public void help() {
        System.out.println("""
                Module 2 commands (Elysia Yung Shi Xi). Times: 2027-01-09T20:00, dates: 2027-01-09 or today
                  m2:status                                   modules plugged in + current settings
                  m2:halls                                    list halls
                M2.1  m2:schedule <hallId> <date>             a hall's shows on a day
                      m2:check <hallId> <start> <minutes>     check a slot for clashes (saves nothing)
                      m2:addshow <hallId> "<movie>" <start> <minutes> <classicRM> <premiumRM> [staffUserId]
                M2.2  m2:seatmap <showId>                     seat map (. free  H held  X booked  M maintenance  V VIP)
                      m2:block <showId> <1A,1B> <MAINTENANCE|VIP> [staffUserId]
                      m2:unblock <showId> <1A,1B> [staffUserId]
                      m2:blocks <showId>                      block/unblock history
                M2.3  m2:price <showId> <seat> [bookingTime]  price breakdown
                      m2:rules                                pricing rules in force
                M2.4  m2:affected <showId>                    confirmed bookings of a show
                      m2:cancel <showId> "<reason>" [staffUserId]
                      m2:reschedule <showId> <newStart> [staffUserId]
                      m2:changes <showId>                     cancel/reschedule history
                M2.5  m2:occupancy <showId>                   how full a show is
                      m2:utilisation <hallId> <date>          how busy a hall is on a day
                Live settings (ConfigAdmin, no restart):
                      m2:reconfig <key> <value>               e.g. m2:reconfig weekendSurchargePercent 30""");
    }

    public void status() {
        HallAdminOperations svc = this.hall;
        if (svc == null) {
            System.out.println("[DEGRADED] Module 2 HallOperationsService is UNAVAILABLE (bundle stopped).");
            return;
        }
        System.out.println("[ONLINE] Module 2 HallOperationsService BOUND | ConfigAdmin="
                + (configAdmin != null ? "BOUND" : "UNAVAILABLE"));
        print(svc.getStatus());
    }

    public void halls() {
        run(svc -> svc.listHalls().forEach(h -> System.out.printf("Hall %s | %s | %s | %s seats%n",
                h.get("hallId"), h.get("hallName"), h.get("theaterName"), h.get("totalSeats"))));
    }

    // ---------------------------------------------------------------- M2.1

    public void schedule(int hallId, String date) {
        run(svc -> {
            List<Map<String, Object>> shows = svc.getHallSchedule(hallId, day(date));
            if (shows.isEmpty()) {
                System.out.println("No shows in hall " + hallId + " on " + day(date) + ".");
            }
            shows.forEach(s -> System.out.printf("Show #%s | %s | %s -> %s (hall free at %s) | %s%n",
                    s.get("showId"), s.get("movieName"), s.get("start"), s.get("end"), s.get("hallFreeAt"), s.get("status")));
        });
    }

    public void check(int hallId, String start, int minutes) {
        run(svc -> {
            Map<String, Object> r = svc.checkSchedule(hallId, "New show", time(start), minutes, null);
            System.out.println((Boolean.TRUE.equals(r.get("conflict")) ? "[CLASH] " : "[FREE] ") + r.get("message"));
        });
    }

    public void addshow(int hallId, String movie, String start, int minutes, int classicPrice, int premiumPrice) {
        addshow(hallId, movie, start, minutes, classicPrice, premiumPrice, null);
    }

    public void addshow(int hallId, String movie, String start, int minutes, int classicPrice, int premiumPrice,
                        Integer staffUserId) {
        run(svc -> {
            Map<String, Object> r = svc.scheduleShow(hallId, movie, time(start), minutes, null, classicPrice,
                    premiumPrice, staffUserId);
            System.out.println("Show #" + r.get("showId") + " created. " + r.get("message"));
        });
    }

    // ---------------------------------------------------------------- M2.2

    @SuppressWarnings("unchecked")
    public void seatmap(int showId) {
        run(svc -> {
            Map<String, Object> map = svc.getSeatMap(showId);
            System.out.printf("Show #%s %s | %s | %s | %s%n", map.get("showId"), map.get("movieName"),
                    map.get("hallName"), map.get("startTime"), map.get("showStatus"));
            System.out.println("            [ SCREEN ]");
            for (Map<String, Object> row : (List<Map<String, Object>>) map.get("rows")) {
                StringBuilder line = new StringBuilder("Row " + row.get("row") + ": ");
                StringBuilder prices = new StringBuilder();
                for (Map<String, Object> seat : (List<Map<String, Object>>) row.get("seats")) {
                    line.append(seat.get("seatNo")).append(symbol(String.valueOf(seat.get("state")))).append("  ");
                    if (prices.isEmpty() && seat.get("currentPrice") != null) {
                        prices.append("  (").append(seat.get("seatType")).append(" now RM ")
                                .append(seat.get("currentPrice")).append(", base RM ").append(seat.get("basePrice")).append(")");
                    }
                }
                System.out.println(line.toString().stripTrailing() + prices);
            }
            System.out.printf("Total %s | available %s | held %s | booked %s | blocked %s%n", map.get("totalSeats"),
                    map.get("availableSeats"), map.get("heldSeats"), map.get("bookedSeats"), map.get("blockedSeats"));
            System.out.println("Legend: . free  H held  X booked  M maintenance  V VIP");
        });
    }

    public void block(int showId, String seatsCsv, String reason) {
        block(showId, seatsCsv, reason, null);
    }

    public void block(int showId, String seatsCsv, String reason, Integer staffUserId) {
        run(svc -> System.out.println(svc.changeSeatBlocks(showId, seats(seatsCsv), reason, null, true, staffUserId)
                .get("message")));
    }

    public void unblock(int showId, String seatsCsv) {
        unblock(showId, seatsCsv, null);
    }

    public void unblock(int showId, String seatsCsv, Integer staffUserId) {
        run(svc -> System.out.println(svc.changeSeatBlocks(showId, seats(seatsCsv), null, null, false, staffUserId)
                .get("message")));
    }

    public void blocks(int showId) {
        run(svc -> {
            List<Map<String, Object>> history = svc.getSeatBlockHistory(showId);
            if (history.isEmpty()) {
                System.out.println("No seat blocks for show " + showId + ".");
            }
            history.forEach(h -> System.out.printf("%s | %s | blocked %s by %s | %s%n", h.get("seatNo"), h.get("reason"),
                    h.get("blockedAt"), h.get("blockedBy"),
                    Boolean.TRUE.equals(h.get("active")) ? "ACTIVE" : "unblocked " + h.get("unblockedAt")));
        });
    }

    // ---------------------------------------------------------------- M2.3

    public void price(int showId, String seatNo) {
        price(showId, seatNo, null);
    }

    public void price(int showId, String seatNo, String bookingTime) {
        run(svc -> {
            Map<String, Object> q = svc.getPriceQuote(showId, seatNo, bookingTime == null ? null : time(bookingTime));
            System.out.printf("Show #%s seat %s (%s) | show starts %s | booked at %s%n", q.get("showId"), q.get("seatNo"),
                    q.get("seatType"), q.get("showStart"), q.get("bookingTime"));
            System.out.println("Base price  : RM " + q.get("basePrice"));
            System.out.println("Rules       : " + q.get("appliedRules"));
            System.out.println("Final price : RM " + q.get("finalPrice"));
        });
    }

    public void rules() {
        run(svc -> print(svc.getPricingRules()));
    }

    // ---------------------------------------------------------------- M2.4

    public void affected(int showId) {
        run(svc -> {
            List<String> refs = svc.detectAffectedBookings(showId);
            System.out.println(refs.size() + " confirmed booking(s) for show " + showId + ": " + refs);
        });
    }

    public void cancel(int showId, String reason) {
        cancel(showId, reason, null);
    }

    public void cancel(int showId, String reason, Integer staffUserId) {
        run(svc -> {
            Map<String, Object> r = svc.cancelShow(showId, reason, staffUserId);
            System.out.println(r.get("message"));
            System.out.println("Affected bookings : " + r.get("affectedBookings"));
            System.out.println("Refunds           : " + r.get("refunds"));
            System.out.println("Refund failures   : " + r.get("refundFailures"));
            System.out.println("Alerts sent/skipped: " + r.get("notificationsSent") + "/" + r.get("notificationsSkipped"));
        });
    }

    public void reschedule(int showId, String newStart) {
        reschedule(showId, newStart, null);
    }

    public void reschedule(int showId, String newStart, Integer staffUserId) {
        run(svc -> {
            Map<String, Object> r = svc.rescheduleShow(showId, time(newStart), null, null, staffUserId);
            System.out.println(r.get("message"));
            System.out.println("Moved from " + r.get("oldStartTime") + " to " + r.get("newStartTime"));
            System.out.println("Alerts sent/skipped: " + r.get("notificationsSent") + "/" + r.get("notificationsSkipped"));
            System.out.println("Module 4 show time updated: " + (Boolean.TRUE.equals(r.get("module4TimeUpdated")) ? "yes" : "no"));
            if (r.get("note") != null) {
                System.out.println("Note: " + r.get("note"));
            }
        });
    }

    public void changes(int showId) {
        run(svc -> {
            List<Map<String, Object>> changes = svc.getShowChanges(showId);
            if (changes.isEmpty()) {
                System.out.println("No changes for show " + showId + ".");
            }
            changes.forEach(c -> System.out.printf("%s | %s -> %s | %s | bookings %s, refunds %s, alerts %s%n",
                    c.get("changeType"), c.get("oldStartTime"), c.get("newStartTime"), c.get("reason"),
                    c.get("affectedBookings"), c.get("refundsIssued"), c.get("notificationsSent")));
        });
    }

    // ---------------------------------------------------------------- M2.5

    public void occupancy(int showId) {
        run(svc -> {
            Map<String, Object> o = svc.getOccupancy(showId);
            System.out.printf("Show #%s %s | %s | %s%n", o.get("showId"), o.get("movieName"), o.get("startTime"), o.get("showStatus"));
            System.out.printf("Occupancy %s%% (%s) = booked %s / sellable %s%n", o.get("occupancyPercent"),
                    o.get("occupancyLevel"), o.get("bookedSeats"), o.get("sellableSeats"));
            System.out.printf("Seats: total %s, blocked %s, held %s, available %s | confirmed revenue RM %s%n",
                    o.get("totalSeats"), o.get("blockedSeats"), o.get("heldSeats"), o.get("availableSeats"),
                    o.get("confirmedRevenue"));
        });
    }

    @SuppressWarnings("unchecked")
    public void utilisation(int hallId, String date) {
        run(svc -> {
            Map<String, Object> u = svc.getHallUtilisation(hallId, day(date));
            System.out.printf("%s on %s | open %s (%s min)%n", u.get("hallName"), u.get("date"), u.get("openingHours"),
                    u.get("openingMinutes"));
            System.out.printf("Utilisation %s%% = screening %s min / %s min | cleaning %s min | idle %s min%n",
                    u.get("utilisationPercent"), u.get("screeningMinutes"), u.get("openingMinutes"),
                    u.get("cleaningMinutes"), u.get("idleMinutes"));
            System.out.printf("Shows %s (cancelled %s) | average occupancy %s%%%n", u.get("showCount"),
                    u.get("cancelledShows"), u.get("averageOccupancyPercent"));
            ((List<Map<String, Object>>) u.get("shows")).forEach(s -> System.out.printf("  #%s %s %s -> %s : %s%%%n",
                    s.get("showId"), s.get("movieName"), s.get("startTime"), s.get("endTime"), s.get("occupancyPercent")));
        });
    }

    // ---------------------------------------------------------------- live settings

    /** Changes one Module 2 setting through OSGi ConfigAdmin; the service picks it up at once via @Modified. */
    public void reconfig(String key, String value) {
        ConfigurationAdmin ca = this.configAdmin;
        if (ca == null) {
            System.out.println("[ERROR] ConfigurationAdmin is not available.");
            return;
        }
        try {
            Configuration config = ca.getConfiguration(HallOperationsServiceImpl.PID, "?");
            Dictionary<String, Object> props = config.getProperties();
            if (props == null) {
                props = new Hashtable<>();
            }
            props.put(key, value);
            config.update(props);
            System.out.println("Sent " + key + "=" + value + " to ConfigAdmin (PID " + HallOperationsServiceImpl.PID
                    + "). Module 2 applies it now, no restart. Check with m2:rules or m2:status.");
        } catch (Exception ex) {
            System.out.println("[ERROR] " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers

    private interface Action {
        void apply(HallAdminOperations svc);
    }

    /** Runs a command; prints a clear message instead of a stack trace when something is refused. */
    private void run(Action action) {
        HallAdminOperations svc = this.hall;
        if (svc == null) {
            System.out.println("[DEGRADED] Module 2 HallOperationsService is UNAVAILABLE (bundle stopped).");
            return;
        }
        try {
            action.apply(svc);
        } catch (RuntimeException ex) {
            System.out.println("[REFUSED] " + ex.getMessage());
        }
    }

    private static void print(Map<String, Object> map) {
        map.forEach((k, v) -> System.out.printf("  %-26s %s%n", k, v));
    }

    private static String symbol(String state) {
        return switch (state) {
            case "BOOKED" -> "X";
            case "HELD" -> "H";
            case "BLOCKED_MAINTENANCE" -> "M";
            case "BLOCKED_VIP" -> "V";
            default -> ".";
        };
    }

    private static List<String> seats(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static LocalDateTime time(String text) {
        try {
            return LocalDateTime.parse(text.trim());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("INVALID_TIME: use the form 2027-01-09T20:00 (got '" + text + "').");
        }
    }

    private static LocalDate day(String text) {
        if ("today".equalsIgnoreCase(text.trim())) {
            return LocalDate.now();
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("INVALID_DATE: use the form 2027-01-09 or today (got '" + text + "').");
        }
    }
}
