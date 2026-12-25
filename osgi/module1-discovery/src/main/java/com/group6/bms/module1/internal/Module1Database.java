package com.group6.bms.module1.internal;

import com.group6.bms.module1.internal.Movie.AgeRating;
import com.group6.bms.module1.internal.Movie.Genre;
import com.group6.bms.module1.internal.Movie.Language;
import org.h2.jdbcx.JdbcDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.group6.bms.module1.internal.Movie.AgeRating.*;
import static com.group6.bms.module1.internal.Movie.Genre.*;
import static com.group6.bms.module1.internal.Movie.Language.*;

/**
 * Module 1's own in-memory H2 database. Module 4's tables are never read here;
 * bookings and shows come only from BookingLifecycleService.
 */
final class Module1Database {

    /** The age is null when the customer has not given one. */
    record Customer(int id, Integer age) {
    }

    @FunctionalInterface
    interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String SELECT_MOVIE = """
            SELECT m.*,
                   (SELECT COUNT(*) FROM reviews r WHERE r.movie_id = m.id) AS review_count,
                   (SELECT COALESCE(SUM(r.score), 0) FROM reviews r WHERE r.movie_id = m.id) AS score_sum
            FROM movies m
            """;

    private final JdbcDataSource dataSource = new JdbcDataSource();

    Module1Database() {
        dataSource.setURL("jdbc:h2:mem:osgi_module1;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        createTables();
        if (findMovies().isEmpty()) { // the data is kept when only this bundle restarts
            addSampleData();
        }
    }

    // ---------------------------------------------------------------- Movies and customers

    List<Movie> findMovies() {
        return query(SELECT_MOVIE + "ORDER BY m.id", Module1Database::toMovie);
    }

    /** Returns null if there is no such movie. */
    Movie findMovie(int movieId) {
        return first(query(SELECT_MOVIE + "WHERE m.id = ?", Module1Database::toMovie, movieId));
    }

    /** Returns null if Module 1 has no record of this customer. */
    Customer findCustomer(int userId) {
        return first(query("SELECT id, age FROM customers WHERE id = ?",
                rs -> new Customer(rs.getInt("id"), rs.getObject("age", Integer.class)), userId));
    }

    void saveCustomerAge(int userId, int age) {
        update("MERGE INTO customers KEY (id) VALUES (?, ?)", userId, age);
    }

    private static Movie toMovie(ResultSet rs) throws SQLException {
        String ageRating = rs.getString("age_rating");
        return new Movie(
                rs.getInt("id"),
                rs.getString("name"),
                Genre.valueOf(rs.getString("genre")),
                Language.valueOf(rs.getString("language")),
                rs.getDouble("starting_rating"),
                rs.getInt("duration_minutes"),
                ageRating != null ? AgeRating.valueOf(ageRating) : null,
                rs.getObject("release_date", LocalDateTime.class),
                rs.getObject("showing_until", LocalDateTime.class),
                rs.getInt("review_count"),
                rs.getInt("score_sum"));
    }

    // ---------------------------------------------------------------- Reviews

    boolean hasReview(int userId, int movieId) {
        return !query("SELECT 1 FROM reviews WHERE user_id = ? AND movie_id = ?", rs -> 1, userId, movieId).isEmpty();
    }

    /** Returns false if the customer has already reviewed this movie. */
    boolean addReview(int userId, int movieId, int score, String comment, LocalDateTime createdAt) {
        return update("INSERT INTO reviews VALUES (?, ?, ?, ?, ?)", userId, movieId, score, comment, createdAt) == 1;
    }

    // ---------------------------------------------------------------- Watchlist and alerts

    record WatchlistEntry(int userId, int movieId) {
    }

    List<WatchlistEntry> findWatchlistWithAlertOn() {
        return query("SELECT user_id, movie_id FROM watchlist WHERE alert_on ORDER BY added_at",
                rs -> new WatchlistEntry(rs.getInt("user_id"), rs.getInt("movie_id")));
    }

    /** Returns false if the movie is already in the customer's watchlist. */
    boolean addToWatchlist(int userId, int movieId, boolean alertOn, LocalDateTime addedAt) {
        return update("INSERT INTO watchlist VALUES (?, ?, ?, ?)", userId, movieId, alertOn, addedAt) == 1;
    }

    /** Returns false if the movie was not in the customer's watchlist. */
    boolean removeFromWatchlist(int userId, int movieId) {
        return update("DELETE FROM watchlist WHERE user_id = ? AND movie_id = ?", userId, movieId) == 1;
    }

    boolean isAlertSent(int userId, int movieId) {
        return !query("SELECT 1 FROM alerts WHERE user_id = ? AND movie_id = ? AND status = 'SENT'", rs -> 1, userId, movieId).isEmpty();
    }

    /** Saves the alert as STORED. Does nothing if this customer already has one for this movie. */
    void addAlert(int userId, int movieId, String message, LocalDateTime createdAt) {
        update("INSERT INTO alerts VALUES (?, ?, ?, 'STORED', ?)", userId, movieId, message, createdAt);
    }

    void markAlertSent(int userId, int movieId) {
        update("UPDATE alerts SET status = 'SENT' WHERE user_id = ? AND movie_id = ?", userId, movieId);
    }

    // ---------------------------------------------------------------- SQL helpers

    <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = prepare(conn, sql, args);
             ResultSet rs = ps.executeQuery()) {
            List<T> rows = new ArrayList<>();
            while (rs.next()) {
                rows.add(mapper.map(rs));
            }
            return rows;
        } catch (SQLException ex) {
            throw new IllegalStateException("Module 1 database query failed", ex);
        }
    }

    /** Returns the number of rows changed, or 0 if a unique rule rejected the row. */
    int update(String sql, Object... args) {
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = prepare(conn, sql, args)) {
            return ps.executeUpdate();
        } catch (SQLException ex) {
            if (UNIQUE_VIOLATION.equals(ex.getSQLState())) {
                return 0;
            }
            throw new IllegalStateException("Module 1 database update failed", ex);
        }
    }

    private static PreparedStatement prepare(Connection conn, String sql, Object... args) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
        return ps;
    }

    private static <T> T first(List<T> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }

    // ---------------------------------------------------------------- Tables and sample data

    private void createTables() {
        update("""
                CREATE TABLE IF NOT EXISTS movies (
                    id INT PRIMARY KEY,
                    name VARCHAR(120) NOT NULL,
                    genre VARCHAR(20) NOT NULL,
                    language VARCHAR(20) NOT NULL,
                    starting_rating DOUBLE PRECISION NOT NULL,
                    duration_minutes INT NOT NULL,
                    age_rating VARCHAR(10),
                    release_date TIMESTAMP NOT NULL,
                    showing_until TIMESTAMP NOT NULL
                )""");
        update("CREATE TABLE IF NOT EXISTS customers (id INT PRIMARY KEY, age INT)");
        update("""
                CREATE TABLE IF NOT EXISTS reviews (
                    user_id INT NOT NULL,
                    movie_id INT NOT NULL,
                    score INT NOT NULL,
                    comment VARCHAR(1000),
                    created_at TIMESTAMP NOT NULL,
                    UNIQUE (user_id, movie_id)
                )""");
        update("""
                CREATE TABLE IF NOT EXISTS watchlist (
                    user_id INT NOT NULL,
                    movie_id INT NOT NULL,
                    alert_on BOOLEAN NOT NULL,
                    added_at TIMESTAMP NOT NULL,
                    UNIQUE (user_id, movie_id)
                )""");
        update("""
                CREATE TABLE IF NOT EXISTS alerts (
                    user_id INT NOT NULL,
                    movie_id INT NOT NULL,
                    message VARCHAR(255) NOT NULL,
                    status VARCHAR(10) NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    UNIQUE (user_id, movie_id)
                )""");
    }

    /**
     * The same movies as Spring Boot. IDs 1 and 2 must match movie_id in Module 4's shows,
     * and those two names must be spelt exactly as Module 4 spells them. All age ratings are sample values.
     */
    private void addSampleData() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime until = now.plusDays(30);
        addMovie(1, "Dune: Part Two", SCIFICTION, ENGLISH, 8.8, 166, P12, now.minusDays(30), until);
        addMovie(2, "Interstellar IMAX", SCIFICTION, ENGLISH, 9.0, 169, P12, now.minusDays(60), now.plusDays(14));
        addMovie(3, "Star Harbour", SCIFICTION, ENGLISH, 7.4, 120, P12, now.minusDays(10), until);
        addMovie(4, "Orbit of Ash", SCIFICTION, TAMIL, 8.1, 120, AGE_16, now.minusDays(5), until);
        addMovie(5, "The Quiet House", HORROR, ENGLISH, 7.9, 120, AGE_18, now.minusDays(12), until);
        addMovie(6, "Night Ferry", HORROR, TAMIL, 6.8, 120, AGE_16, now.minusDays(8), until);
        addMovie(7, "Paper Kites", ROMANTIC, HINDI, 7.2, 120, U, now.minusDays(15), until);
        addMovie(8, "Laugh Track", COMEDY, ENGLISH, 6.5, 120, P12, now.minusDays(7), until);
        addMovie(9, "Iron Monsoon", ACTION, TAMIL, 8.3, 120, AGE_16, now.minusDays(4), until);
        addMovie(10, "Little Comet", ANIMATED, ENGLISH, 8.0, 120, U, now.minusDays(9), until);
        addMovie(11, "Comet Riders", SCIFICTION, ENGLISH, 7.8, 120, P12, now.plusHours(3), now.plusDays(60));
        addMovie(12, "Ocean Archive", DOCUMENTARY, ENGLISH, 8.6, 120, U, now.minusDays(200), now.minusDays(100));

        addCustomer(1, 22);
        addCustomer(2, 21);
        addCustomer(3, 11);
        addCustomer(4, null); // age not given
    }

    private void addMovie(int id, String name, Genre genre, Language language, double startingRating, int minutes,
                          AgeRating ageRating, LocalDateTime released, LocalDateTime showingUntil) {
        update("INSERT INTO movies VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", id, name, genre.name(), language.name(),
                startingRating, minutes, ageRating.name(), released, showingUntil);
    }

    private void addCustomer(int id, Integer age) {
        update("INSERT INTO customers VALUES (?, ?)", id, age);
    }
}
