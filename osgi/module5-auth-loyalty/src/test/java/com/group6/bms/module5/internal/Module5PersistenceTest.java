package com.group6.bms.module5.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Data is kept in a file, so stopping and starting Module 5 loses nothing. */
class Module5PersistenceTest extends Module5TestSupport {

    @TempDir
    Path folder;

    @Test
    void accountsPointsRolesAndAuditLogSurviveARestart() {
        Module5Settings onDisk = settings();
        onDisk.jdbcUrl = Module5Operations.fileUrl(folder.resolve("with space").toString());
        restart(onDisk);

        int user = newCustomer("aina");
        String staffToken = newUserWithRole("staff", Role.CINEMA_STAFF);
        earn(user, 600);
        ops.redeem(loginAs("aina"), 100, "request-0001");
        int removed = newCustomer("removed");
        ops.setActive(adminToken(), removed, false, "Duplicate account");
        var history = ops.history(loginAs("aina"), null);
        var audit = ops.auditLog(adminToken(), removed);

        restart(onDisk);

        String token = loginAs("aina");
        assertEquals(500, ops.membership(token, null).pointsBalance());
        assertEquals(Tier.SILVER, ops.membership(token, null).tier());
        assertEquals(history, ops.history(token, null));
        assertEquals(audit, ops.auditLog(adminToken(), removed));
        assertRefused("ACCOUNT_DEACTIVATED", () -> loginAs("removed"));
        assertDoesNotThrow(() -> ops.listAccounts(staffToken), "same signing secret, so the token is still valid");
        assertRefused("DUPLICATE_REDEMPTION", () -> ops.redeem(token, 100, "request-0001"));
        assertRefused("NO_ELIGIBLE_BOOKING", () -> shared.accrueLoyaltyPoints(user, new java.math.BigDecimal("600.00")));
        assertEquals(4, ops.listAccounts(adminToken()).size(), "the first administrator must not be created twice");
        assertTrue(newCustomer("later") > removed, "ids must not be reused");
    }

    @Test
    void reversalStillFindsTheRightAttemptAfterARestart() {
        Module5Settings onDisk = settings();
        onDisk.jdbcUrl = Module5Operations.fileUrl(folder.toString());
        restart(onDisk);
        int user = newCustomer("aina");
        earn(user, 500);
        shared.redeemForCheckout(user, 200, "HOLD-AAAA", "HOLD-AAAA-1");
        shared.confirmCheckoutRedemption("HOLD-AAAA-1");
        shared.redeemForCheckout(user, 200, "HOLD-BBBB", "HOLD-BBBB-1");

        restart(onDisk);

        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-AAAA-1"));
        assertTrue(shared.reverseCheckoutRedemption(user, "HOLD-BBBB-1"));
        restart(onDisk);
        assertFalse(shared.reverseCheckoutRedemption(user, "HOLD-BBBB-1"));
        assertEquals(300, ops.membership(loginAs("aina"), null).pointsBalance());
    }

    @Test
    void missingDataFolderIsCreated() {
        Path data = folder.resolve("new").resolve("nested");
        Module5Settings onDisk = settings();
        onDisk.jdbcUrl = Module5Operations.fileUrl(data.toString());
        restart(onDisk);
        assertTrue(Files.exists(data.resolve("module5.mv.db")));
    }

    @Test
    void withoutConfiguredSecretTokensEndAtRestart() {
        Module5Settings noSecret = settings();
        noSecret.jwtSecret = "";
        noSecret.jdbcUrl = Module5Operations.fileUrl(folder.toString());
        restart(noSecret);
        newCustomer("aina");
        String token = loginAs("aina");
        restart(noSecret);
        assertRefused("INVALID_TOKEN", () -> ops.profile(token));
        assertNotNull(loginAs("aina"));
    }

    private void restart(Module5Settings settings) {
        ops.deactivate();
        ops = start(settings);
        shared.setOperations(ops);
    }
}
