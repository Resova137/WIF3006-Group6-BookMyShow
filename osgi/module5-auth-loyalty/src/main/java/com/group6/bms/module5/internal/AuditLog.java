package com.group6.bms.module5.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

/** Append-only record of account activity (M5.5). Never contains passwords, hashes or tokens. */
final class AuditLog {

    private static final int MAX_DETAILS = 255;

    enum Action {
        ACCOUNT_REGISTERED, LOGIN_SUCCEEDED, LOGIN_FAILED, LOGIN_BLOCKED_INACTIVE, ROLE_CHANGED,
        ACCOUNT_DEACTIVATED, ACCOUNT_REACTIVATED, POINTS_ACCRUED, POINTS_REDEEMED, REDEMPTION_REVERSED
    }

    /** The actor is null when the user acted without logging in, or when another module made the call. */
    record Entry(long id, int targetUserId, Integer actorUserId, String action, String details, LocalDateTime createdAt) {
    }

    private AuditLog() {
    }

    /** Uses the caller's transaction, so the audit row is saved only if the change it describes is saved. */
    static void record(Connection conn, int targetUserId, Integer actorUserId, Action action, String details,
                       LocalDateTime now) throws SQLException {
        String text = details.length() > MAX_DETAILS ? details.substring(0, MAX_DETAILS) : details;
        Module5Database.update(conn, "INSERT INTO m5_audit_logs (target_user_id, actor_user_id, action, details, created_at) "
                + "VALUES (?, ?, ?, ?, ?)", targetUserId, actorUserId, action.name(), text, now);
    }

    /** Newest first. */
    static List<Entry> findForUser(Connection conn, int userId) throws SQLException {
        return Module5Database.query(conn, "SELECT * FROM m5_audit_logs WHERE target_user_id = ? ORDER BY id DESC",
                rs -> new Entry(rs.getLong("id"), rs.getInt("target_user_id"), rs.getObject("actor_user_id", Integer.class),
                        rs.getString("action"), rs.getString("details"), rs.getObject("created_at", LocalDateTime.class)),
                userId);
    }
}
