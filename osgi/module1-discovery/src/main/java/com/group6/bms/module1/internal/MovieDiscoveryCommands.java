package com.group6.bms.module1.internal;

import com.group6.bms.api.module1.MovieDiscoveryService;
import com.group6.bms.api.module3.NotificationAnalyticsService;
import com.group6.bms.api.module4.BookingLifecycleService;
import com.group6.bms.api.module5.AuthLoyaltyService;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;

/**
 * Felix shell commands for Module 1 (Abdul Hafiz, 22001157), under scope "m1". Type m1:help for the list.
 * They only read input and print results; the rules are in {@link MovieDiscoveryServiceImpl}.
 */
@Component(
        service = MovieDiscoveryCommands.class,
        immediate = true,
        property = {
                "osgi.command.scope=m1",
                "osgi.command.function=help",
                "osgi.command.function=status",
                "osgi.command.function=search",
                "osgi.command.function=review",
                "osgi.command.function=recommend",
                "osgi.command.function=watch",
                "osgi.command.function=unwatch",
                "osgi.command.function=alerts",
                "osgi.command.function=age",
                "osgi.command.function=setage",
                "osgi.command.function=clock"
        }
)
public class MovieDiscoveryCommands {

    @Reference
    private MovieDiscoveryService module1;

    @Reference
    private ConfigurationAdmin configAdmin;

    private BundleContext context;

    @Activate
    protected void activate(BundleContext context) {
        this.context = context;
        System.out.println("[OSGi Module 1] Gogo commands registered under scope 'm1' (type m1:help)");
    }

    public void help() {
        System.out.println("""
                Module 1 commands (Abdul Hafiz)
                      m1:status                                    modules plugged in + demo clock
                M1.1  m1:search                                    all movies, best rated first
                      m1:search <genre> <language> <minRating> <status>   use "any" to leave a filter out
                M1.2  m1:review <userId> <movieId> <1-10> "<comment>"
                M1.3  m1:recommend <userId>
                M1.4  m1:watch <userId> <movieId>                  alert me when this movie starts showing
                      m1:unwatch <userId> <movieId>
                      m1:alerts [staffUserId]                      send now-showing alerts
                M1.5  m1:age <userId> <movieId>                    age rating check used by Module 4
                      m1:setage <userId> <age>                     save the age of a registered customer (m5:register)
                Demo  m1:clock <hours>                             run Module 1's clock ahead (0 = real time)""");
    }

    public void status() {
        System.out.println("[ONLINE] Module 1 MovieDiscoveryService | clock " + clockOffset() + " hour(s) ahead");
        System.out.println("  Module 3 (alert delivery)  " + state(NotificationAnalyticsService.class));
        System.out.println("  Module 4 (bookings)        " + state(BookingLifecycleService.class));
        System.out.println("  Module 5 (staff check)     " + state(AuthLoyaltyService.class));
    }

    private String state(Class<?> service) {
        return context.getServiceReference(service) != null ? "CONNECTED" : "UNAVAILABLE";
    }

    /** M1.1, for example: m1:search scifiction english 8 now_showing */
    public void search(String genre, String language, String minRating, String releaseStatus) {
        run(() -> {
            Map<String, Object> found = module1.searchAndRank(
                    filter(genre), filter(language), number(filter(minRating)), filter(releaseStatus));
            System.out.printf("[M1.1 SEARCH] Result=%s | Relaxed filters=%s%n", found.get("result"), found.get("relaxedFilters"));
            for (Object row : (List<?>) found.get("movies")) {
                Map<?, ?> movie = (Map<?, ?>) row;
                System.out.println(movieLine(movie) + (movie.containsKey("matchScore")
                        ? " | Match=" + movie.get("matchScore") + " Missed=" + movie.get("missedFilters") : ""));
            }
        });
    }

    public void search() {
        search("any", "any", "any", "any");
    }

    /** M1.2, for example: m1:review 1 2 10 "Great movie" */
    public void review(int userId, int movieId, int score, String comment) {
        run(() -> {
            Map<String, Object> r = module1.submitVerifiedReview(userId, movieId, score, comment);
            System.out.printf("[M1.2 REVIEW] Accepted for %s | Score=%s | Rating %s -> %s (%s review(s))%n",
                    r.get("movieName"), r.get("score"), r.get("oldRating"), r.get("newRating"), r.get("reviewCount"));
        });
    }

    /** M1.3 */
    public void recommend(int userId) {
        run(() -> {
            List<Map<String, Object>> movies = module1.recommendMovies(userId, 5);
            System.out.printf("[M1.3 RECOMMEND] %d movie(s) for user %d%n", movies.size(), userId);
            for (Map<String, Object> movie : movies) {
                System.out.printf("%s | Score=%s | %s%s%n", movieLine(movie), movie.get("score"), movie.get("reason"),
                        Boolean.TRUE.equals(movie.get("guardianRequired")) ? " | Guardian required" : "");
            }
        });
    }

    /** M1.4 */
    public void watch(int userId, int movieId) {
        run(() -> System.out.println("[M1.4 WATCHLIST] " + module1.manageWatchlist(userId, movieId, true)));
    }

    public void unwatch(int userId, int movieId) {
        run(() -> System.out.println("[M1.4 WATCHLIST] " + module1.manageWatchlist(userId, movieId, false)));
    }

    /** M1.4. The staff user ID is only needed once Module 5 is running. */
    public void alerts() {
        run(() -> System.out.println("[M1.4 ALERTS] " + module1.sendNowShowingAlerts(null)));
    }

    public void alerts(int staffUserId) {
        run(() -> System.out.println("[M1.4 ALERTS] " + module1.sendNowShowingAlerts(staffUserId)));
    }

    /** M1.5 */
    public void age(int userId, int movieId) {
        run(() -> {
            Map<String, Object> r = module1.checkAgeEligibility(userId, movieId);
            System.out.printf("[M1.5 AGE CHECK] %s (%s) | Movie rated %s | %s%n",
                    r.get("decision"), r.get("reasonCode"), r.get("ageRating"), r.get("reason"));
        });
    }

    /** Supporting: gives a registered customer an age. */
    public void setage(int userId, int age) {
        run(() -> {
            // The age setter is not in the shared API, so use this bundle's own class.
            ((MovieDiscoveryServiceImpl) module1).setCustomerAge(userId, age);
            System.out.println("[M1.5 PROFILE] Customer " + userId + " is now " + age + " years old.");
        });
    }

    /** Demo only. Saves the setting in ConfigAdmin, which passes it to the running service without a restart. */
    public void clock(long hoursAhead) throws Exception {
        Dictionary<String, Object> settings = new Hashtable<>();
        settings.put(MovieDiscoveryServiceImpl.CLOCK_OFFSET_HOURS, hoursAhead);
        configAdmin.getConfiguration(MovieDiscoveryServiceImpl.PID, "?").update(settings);

        // ConfigAdmin applies the change in the background, so wait until the service shows it.
        for (int attempt = 0; attempt < 100 && clockOffset() != hoursAhead; attempt++) {
            Thread.sleep(30);
        }
        System.out.println(clockOffset() == hoursAhead
                ? "[M1 CLOCK] Module 1 now runs " + hoursAhead + " hour(s) ahead of real time. Other modules are not affected."
                : "[M1 CLOCK] Saved, but Module 1 has not applied it yet. Check with m1:status.");
    }

    private long clockOffset() {
        ServiceReference<MovieDiscoveryService> service = context.getServiceReference(MovieDiscoveryService.class);
        Object hours = service == null ? null : service.getProperty(MovieDiscoveryServiceImpl.CLOCK_OFFSET_HOURS);
        return hours instanceof Number n ? n.longValue() : 0;
    }

    // ---------------------------------------------------------------- Helpers

    /** Prints a clear message instead of a stack trace when a request is refused. */
    private static void run(Runnable command) {
        try {
            command.run();
        } catch (RuntimeException ex) {
            System.out.println("[M1 REFUSED] " + ex.getMessage());
        }
    }

    private static String filter(String value) {
        return value.isBlank() || "any".equalsIgnoreCase(value.trim()) ? null : value;
    }

    private static Double number(String minRating) {
        try {
            return minRating == null ? null : Double.valueOf(minRating.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("INVALID_FILTER: minRating must be a number or 'any'.");
        }
    }

    private static String movieLine(Map<?, ?> m) {
        return String.format("  #%s %s | %s %s | Rating=%s | Age=%s | %s", m.get("movieId"), m.get("movieName"),
                m.get("genre"), m.get("language"), m.get("rating"), m.get("ageRating"), m.get("releaseStatus"));
    }
}
