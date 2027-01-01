package com.group6.bms.module1.internal;

import org.h2.jdbcx.JdbcConnectionPool;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.framework.BundleContext;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Customer ages, kept in a file so they are still there after Felix restarts.
 * The file sits in Module 5's data folder because the ages belong to Module 5's accounts:
 * both survive a restart together, and deleting the folder resets both.
 * If the file cannot be opened, Module 1 still runs and every age is unknown, so 16 and 18 movies stay blocked.
 */
final class CustomerAges implements AutoCloseable {

    private final JdbcConnectionPool pool; // null if the file could not be opened

    CustomerAges(BundleContext context) {
        JdbcConnectionPool opened = null;
        try {
            opened = open(context);
        } catch (SQLException | RuntimeException ex) {
            System.out.println("[OSGi Module 1] WARNING: saved customer ages could not be opened, so every age is unknown. "
                    + "If another Felix uses the same data folder, stop it and restart Module 1. Cause: " + ex.getMessage());
        }
        pool = opened;
    }

    private static JdbcConnectionPool open(BundleContext context) throws SQLException {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:file:" + dataFolder(context).resolve("module1-ages").toString().replace('\\', '/')
                + ";WRITE_DELAY=0;TRACE_LEVEL_FILE=0");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcConnectionPool pool = JdbcConnectionPool.create(dataSource);
        try (Connection conn = pool.getConnection(); PreparedStatement ps = conn.prepareStatement(
                "CREATE TABLE IF NOT EXISTS customers (id INT PRIMARY KEY, age INT)")) {
            ps.executeUpdate();
            return pool;
        } catch (SQLException | RuntimeException ex) {
            pool.dispose();
            throw ex;
        }
    }

    /** The same settings and default as Module 5. */
    private static Path dataFolder(BundleContext context) {
        String folder = context.getProperty("bms.module5.data.dir");
        if (folder == null || folder.isBlank()) {
            folder = System.getenv("BMS_MODULE5_DATA_DIR");
        }
        return Path.of(folder == null || folder.isBlank() ? "bms-data" : folder.trim()).toAbsolutePath().normalize();
    }

    /** Returns null if the customer's age is not known. */
    Integer find(int userId) {
        if (pool == null) {
            return null;
        }
        try (Connection conn = pool.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT age FROM customers WHERE id = ?")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject("age", Integer.class) : null;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Module 1 could not read a customer's age", ex);
        }
    }

    void save(int userId, int age) {
        if (pool == null) {
            throw new IllegalStateException("AGES_UNAVAILABLE: Ages cannot be saved because their file could not be opened.");
        }
        try (Connection conn = pool.getConnection();
             PreparedStatement ps = conn.prepareStatement("MERGE INTO customers KEY (id) VALUES (?, ?)")) {
            ps.setInt(1, userId);
            ps.setInt(2, age);
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Module 1 could not save a customer's age", ex);
        }
    }

    @Override
    public void close() {
        if (pool != null) {
            pool.dispose();
        }
    }
}
