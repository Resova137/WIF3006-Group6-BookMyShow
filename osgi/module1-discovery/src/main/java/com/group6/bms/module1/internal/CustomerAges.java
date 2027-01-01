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
 */
final class CustomerAges implements AutoCloseable {

    private final JdbcConnectionPool pool;

    CustomerAges(BundleContext context) {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:file:" + dataFolder(context).resolve("module1-ages").toString().replace('\\', '/')
                + ";WRITE_DELAY=0;TRACE_LEVEL_FILE=0");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        pool = JdbcConnectionPool.create(dataSource);
        try (Connection conn = pool.getConnection(); PreparedStatement ps = conn.prepareStatement(
                "CREATE TABLE IF NOT EXISTS customers (id INT PRIMARY KEY, age INT)")) {
            ps.executeUpdate();
        } catch (SQLException ex) {
            pool.dispose();
            throw new IllegalStateException("Module 1 could not open its customer ages. Is another Felix using the same data folder?", ex);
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

    /** Returns null if the customer has not given an age. */
    Integer find(int userId) {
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
        pool.dispose();
    }
}
