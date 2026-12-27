package com.group6.bms.module5.internal;

import com.group6.bms.module5.internal.AuditLog.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** M5.2 role checks and M5.5 account status and audit log. */
class Module5RbacTest extends Module5TestSupport {

    private static final int ADMIN = AccountService.FIRST_ADMIN_ID;

    @Test
    void customerIsDeniedStaffAndAdministratorOperations() {
        int other = newCustomer("other");
        newCustomer("aina");
        String token = loginAs("aina");
        String booking = addBooking(other, "20.00", "CONFIRMED");

        assertRefused("ACCESS_DENIED", () -> ops.listAccounts(token));
        assertRefused("ACCESS_DENIED", () -> ops.accrue(token, other, booking));
        assertRefused("ACCESS_DENIED", () -> ops.account(token, other));
        assertRefused("ACCESS_DENIED", () -> ops.membership(token, other));
        assertRefused("ACCESS_DENIED", () -> ops.history(token, other));
        assertRefused("ACCESS_DENIED", () -> ops.changeRole(token, other, "ADMIN"));
        assertRefused("ACCESS_DENIED", () -> ops.setActive(token, other, false, "x"));
        assertRefused("ACCESS_DENIED", () -> ops.auditLog(token, other));
    }

    @Test
    void staffMayUseStaffOperationsButNotAdministratorOperations() {
        int customer = newCustomer("aina");
        String staff = newUserWithRole("staff", Role.CINEMA_STAFF);
        String booking = addBooking(customer, "20.00", "CONFIRMED");

        assertEquals(3, ops.listAccounts(staff).size());
        assertEquals(20, ops.accrue(staff, customer, booking).pointsEarned());
        assertRefused("ACCESS_DENIED", () -> ops.changeRole(staff, customer, "CINEMA_STAFF"));
        assertRefused("ACCESS_DENIED", () -> ops.setActive(staff, customer, false, "x"));
        assertRefused("ACCESS_DENIED", () -> ops.auditLog(staff, customer));
    }

    @Test
    void administratorAssignsRolesAndTheyApplyToTokensAlreadyIssued() {
        int id = newCustomer("aina");
        String token = loginAs("aina");
        assertRefused("ACCESS_DENIED", () -> ops.listAccounts(token));

        assertEquals(Role.CINEMA_STAFF, ops.changeRole(adminToken(), id, "staff").role());
        assertDoesNotThrow(() -> ops.listAccounts(token));

        ops.changeRole(adminToken(), id, "CUSTOMER");
        assertRefused("ACCESS_DENIED", () -> ops.listAccounts(token));
        assertRefused("ROLE_UNCHANGED", () -> ops.changeRole(adminToken(), id, "CUSTOMER"));
        assertRefused("INVALID_ROLE", () -> ops.changeRole(adminToken(), id, "OWNER"));
        assertRefused("USER_NOT_FOUND", () -> ops.changeRole(adminToken(), 999, "ADMIN"));
    }

    @Test
    void registrationNeverCreatesAnAdministrator() {
        int id = ops.register("ADMIN", "role=ADMIN@test.local", PASSWORD).userId();
        assertFalse(shared.hasRole(id, "ADMIN"));
        assertFalse(shared.hasRole(id, "CINEMA_STAFF"));
        assertTrue(shared.hasRole(id, "CUSTOMER"));
    }

    @Test
    void administratorsCannotRemoveTheirOwnAccess() {
        newUserWithRole("second", Role.ADMIN); // so this is not the last-administrator rule
        assertRefused("SELF_ROLE_CHANGE", () -> ops.changeRole(adminToken(), ADMIN, "CUSTOMER"));
        assertRefused("SELF_DEACTIVATION", () -> ops.setActive(adminToken(), ADMIN, false, "leaving"));
    }

    @Test
    void lastActiveAdministratorIsProtected() {
        // Another module has no actor, so the self rule does not apply and only the last-administrator rule can stop it
        assertRefused("LAST_ADMIN", () -> shared.setAccountActiveAndGetAudit(ADMIN, false, "peer request"));

        String second = newUserWithRole("second", Role.ADMIN);
        int secondId = ops.profile(second).userId();
        ops.setActive(second, ADMIN, false, "on leave");
        // An inactive administrator does not count
        assertRefused("LAST_ADMIN", () -> shared.setAccountActiveAndGetAudit(secondId, false, "peer request"));
        assertTrue(shared.hasRole(secondId, "ADMIN"));
    }

    @Test
    void twoAdministratorsDemotingEachOtherLeaveOne() throws Exception {
        for (int round = 0; round < 5; round++) {
            String second = newUserWithRole("second" + round, Role.ADMIN);
            int secondId = ops.profile(second).userId();
            String first = adminToken();

            List<Object> results = runTogether(List.of(
                    () -> ops.changeRole(first, secondId, "CUSTOMER"),
                    () -> ops.changeRole(second, ADMIN, "CUSTOMER")));

            assertEquals(1, results.stream().filter(RuntimeException.class::isInstance).count(), results.toString());
            if (!shared.hasRole(ADMIN, "ADMIN")) {
                ops.changeRole(second, ADMIN, "ADMIN");
                ops.changeRole(first, secondId, "CUSTOMER");
            }
        }
    }

    @Test
    void sharedRoleCheckFollowsTheHierarchyAndRefusesUnknownOrInactiveUsers() {
        int staff = ops.profile(newUserWithRole("staff", Role.CINEMA_STAFF)).userId();

        assertTrue(shared.hasRole(ADMIN, "CINEMA_STAFF"));
        assertTrue(shared.hasRole(staff, "ROLE_STAFF"));
        assertFalse(shared.hasRole(staff, "ADMIN"));
        assertFalse(shared.hasRole(staff, "OWNER"));
        assertFalse(shared.hasRole(staff, null));
        assertFalse(shared.hasRole(999, "CUSTOMER"));
        ops.setActive(adminToken(), staff, false, "left");
        assertFalse(shared.hasRole(staff, "CUSTOMER"));
    }

    @Test
    void statusChangesAreAuditedWithActorReasonAndTime() {
        int id = newCustomer("aina");

        ops.setActive(adminToken(), id, false, "  Chargeback  ");
        assertRefused("ACCOUNT_ALREADY_INACTIVE", () -> ops.setActive(adminToken(), id, false, "again"));
        assertRefused("REASON_REQUIRED", () -> ops.setActive(adminToken(), id, true, " "));
        List<Map<String, Object>> audit = shared.setAccountActiveAndGetAudit(id, true, "Resolved");

        assertEquals(List.of("ACCOUNT_REACTIVATED", "ACCOUNT_DEACTIVATED", "ACCOUNT_REGISTERED"),
                audit.stream().map(e -> e.get("action")).toList());
        assertEquals("Resolved", audit.get(0).get("details"));
        assertNull(audit.get(0).get("actorUserId"), "requested by another module");
        Entry deactivated = ops.auditLog(adminToken(), id).get(1);
        assertEquals(ADMIN, deactivated.actorUserId());
        assertEquals(id, deactivated.targetUserId());
        assertEquals("Chargeback", deactivated.details());
        assertEquals("2027-01-10T12:00", deactivated.createdAt().toString());
    }
}
