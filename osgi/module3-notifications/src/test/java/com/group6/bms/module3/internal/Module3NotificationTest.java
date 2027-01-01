package com.group6.bms.module3.internal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class Module3NotificationTest {

    private NotificationAnalyticsServiceImpl service;
    private String jdbcUrl;

    @BeforeEach
    void setUp() {

        jdbcUrl = "jdbc:h2:mem:m3_test_"
                + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";

        service = new NotificationAnalyticsServiceImpl();
        service.initializeDatabase(jdbcUrl);
    }

    @AfterEach
    void tearDown() throws Exception {

        service.deactivate();

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");
             var stmt = conn.createStatement()) {

            stmt.execute("SHUTDOWN");
        }
    }

    @Test
    void dispatchNotificationReturnsSimulatedSent() {

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1,
                        "EMAIL",
                        "NOW_SHOWING",
                        "Dune is now showing!");

        assertNotNull(result.get("notificationId"));
        assertEquals(1, result.get("userId"));
        assertEquals("EMAIL", result.get("channel"));
        assertEquals("NOW_SHOWING", result.get("eventType"));
        assertEquals("SIMULATED_SENT", result.get("status"));

        assertEquals(
                "[SIMULATED / SANDBOX] Dune is now showing!",
                result.get("message"));

        assertNotNull(result.get("createdAt"));
    }

    @Test
    void nullValuesUseDefaultChannelAndEventType() {

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1, null, null, null);

        assertEquals("IN_APP", result.get("channel"));
        assertEquals("GENERAL", result.get("eventType"));
        assertEquals("[SIMULATED / SANDBOX] ",
                result.get("message"));
    }

    @Test
    void channelAndEventTypeAreNormalized() {

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1,
                        " email ",
                        " now_showing ",
                        "Test");

        assertEquals("EMAIL", result.get("channel"));
        assertEquals("NOW_SHOWING", result.get("eventType"));
    }

    @Test
    void longMessageIsTruncatedToDatabaseLimit() {

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1,
                        "EMAIL",
                        "GENERAL",
                        "X".repeat(2000));

        String message = (String) result.get("message");

        assertEquals(1000, message.length());

        assertTrue(message.startsWith(
                "[SIMULATED / SANDBOX] "));
    }

    @Test
    void unicodeTruncationDoesNotSplitSurrogatePair() {

        String prefix = "[SIMULATED / SANDBOX] ";

        String input = "X".repeat(
                1000 - prefix.length() - 1)
                + "\uD83D\uDE00";

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1, "EMAIL", "GENERAL", input);

        String message = (String) result.get("message");

        assertEquals(999, message.length());

        assertFalse(Character.isHighSurrogate(
                message.charAt(message.length() - 1)));
    }

    @Test
    void notificationIsPersistedInDatabase() throws Exception {

        Map<String, Object> result =
                service.dispatchSimulatedNotification(
                        1, "EMAIL", "GENERAL", "Database test");

        try (var conn = DriverManager.getConnection(
                jdbcUrl, "sa", "");

             var ps = conn.prepareStatement(
                     """
                     SELECT user_id, channel, event_type,
                            message, status
                     FROM m3_notification_logs
                     WHERE id = ?
                     """)) {

            ps.setInt(1,
                    ((Number) result.get("notificationId"))
                            .intValue());

            try (var rs = ps.executeQuery()) {

                assertTrue(rs.next());

                assertEquals(1, rs.getInt("user_id"));
                assertEquals("EMAIL", rs.getString("channel"));
                assertEquals("GENERAL", rs.getString("event_type"));
                assertEquals("SIMULATED_SENT", rs.getString("status"));

                assertEquals(
                        "[SIMULATED / SANDBOX] Database test",
                        rs.getString("message"));

                assertFalse(rs.next());
            }
        }
    }
}