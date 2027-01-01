package com.group6.bms.module5.internal;

import com.group6.bms.module5.internal.AccountService.Account;
import com.group6.bms.module5.internal.AccountService.Login;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** M5.1 registration, password hashing, login and JWT checks. */
class Module5AuthenticationTest extends Module5TestSupport {

    @Test
    void registrationCreatesAnActiveCustomerWithABronzeLoyaltyAccount() {
        Account a = ops.register(" Aina ", " Aina@Test.Local ", PASSWORD);

        assertEquals("Aina", a.name());
        assertEquals("aina@test.local", a.email());
        assertEquals(Role.CUSTOMER, a.role());
        assertTrue(a.active());
        var membership = ops.membership(loginAs("aina"), null);
        assertEquals(Tier.BRONZE, membership.tier());
        assertEquals(0, membership.pointsBalance());
    }

    @Test
    void passwordIsStoredOnlyAsABcryptHash() throws Exception {
        int id = newCustomer("aina");

        String stored = readDirectly("SELECT password_hash FROM m5_users WHERE user_id = " + id);

        assertTrue(stored.startsWith("$2a$10$"), "must be a BCrypt hash");
        assertFalse(stored.contains(PASSWORD));
        assertTrue(BCrypt.checkpw(PASSWORD, stored));
        assertEquals("0", readDirectly("SELECT COUNT(*) FROM m5_audit_logs WHERE details LIKE '%" + PASSWORD + "%' OR details LIKE '%$2a$%'"));
    }

    @Test
    void duplicateEmailIsRefusedWhateverItsCase() {
        newCustomer("aina");
        assertRefused("EMAIL_ALREADY_REGISTERED", () -> ops.register("Other", "AINA@test.local", PASSWORD));
    }

    @Test
    void sameEmailRegisteredAtTheSameTimeCreatesOneAccount() throws Exception {
        List<Object> results = runTogether(Collections.nCopies(6, () -> ops.register("Race", "race@test.local", PASSWORD)));

        assertEquals(1, results.stream().filter(Account.class::isInstance).count(), results.toString());
        assertEquals(5, countRefused(results, "EMAIL_ALREADY_REGISTERED"), results.toString());
    }

    @Test
    void invalidRegistrationDetailsAreRefused() {
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", "short1"));
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", "onlyletters"));
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", "1234567890"));
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", "a1" + "x".repeat(71)));
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", "a1" + "é".repeat(36)));
        assertRefused("INVALID_PASSWORD", () -> ops.register("A", "a@test.local", null));
        assertRefused("INVALID_REQUEST", () -> ops.register("A", "not-an-email", PASSWORD));
        assertRefused("INVALID_REQUEST", () -> ops.register(" ", "a@test.local", PASSWORD));
    }

    @Test
    void loginReturnsASignedTokenThroughTheSharedService() throws Exception {
        int id = newCustomer("aina");

        Map<String, Object> result = shared.authenticateAndIssueToken("AINA@test.local", PASSWORD);

        assertEquals(id, result.get("userId"));
        assertEquals("CUSTOMER", result.get("role"));
        assertEquals("Bearer", result.get("tokenType"));
        assertEquals(3600L, result.get("expiresInSeconds"));
        assertFalse(result.toString().contains("$2a$") || result.toString().contains(PASSWORD));
        String token = (String) result.get("accessToken");
        assertEquals(id, ops.profile(token).userId());
        assertFalse(SignedJWT.parse(token).getJWTClaimsSet().toString().contains("aina"), "no personal data in the token");
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameMessage() {
        int id = newCustomer("aina");

        var wrongPassword = assertThrows(Module5Exception.class, () -> ops.login("aina@test.local", "Wrong1234"));
        var unknownEmail = assertThrows(Module5Exception.class, () -> ops.login("nobody@test.local", PASSWORD));

        assertEquals("INVALID_CREDENTIALS", wrongPassword.code());
        assertEquals(wrongPassword.getMessage(), unknownEmail.getMessage());
        assertEquals("LOGIN_FAILED", ops.auditLog(adminToken(), id).get(0).action());
        assertRefused("INVALID_CREDENTIALS", () -> ops.login(null, null));
    }

    @Test
    void passwordLongerThanBcryptReadsIsNotAcceptedAsAMatch() {
        String longest = "a1" + "x".repeat(70);
        ops.register("Long", "long@test.local", longest);
        assertNotNull(ops.login("long@test.local", longest));
        assertRefused("INVALID_CREDENTIALS", () -> ops.login("long@test.local", longest + "extra"));
    }

    @Test
    void deactivatedAccountCannotLogInAndItsOldTokenStopsWorking() {
        int id = newCustomer("aina");
        String oldToken = loginAs("aina");
        ops.setActive(adminToken(), id, false, "Chargeback");

        assertRefused("ACCOUNT_DEACTIVATED", () -> loginAs("aina"));
        assertRefused("INVALID_CREDENTIALS", () -> ops.login("aina@test.local", "Wrong1234"));
        assertRefused("INVALID_TOKEN", () -> ops.profile(oldToken));

        ops.setActive(adminToken(), id, true, "Resolved");
        assertEquals(id, ops.profile(loginAs("aina")).userId());
    }

    @Test
    void expiredTokenIsRefused() {
        newCustomer("aina");
        String token = loginAs("aina");

        clock.now = clock.now.plusSeconds(3599);
        assertDoesNotThrow(() -> ops.profile(token));
        clock.now = clock.now.plusSeconds(1);
        assertRefused("TOKEN_EXPIRED", () -> ops.profile(token));
    }

    @Test
    void forgedTokensAreRefused() throws Exception {
        int admin = AccountService.FIRST_ADMIN_ID;
        String good = adminToken();
        assertEquals(admin, ops.profile(good).userId());

        String[] parts = good.split("\\.");
        newCustomer("aina");
        String[] other = loginAs("aina").split("\\.");
        assertRefused("INVALID_TOKEN", () -> ops.profile(other[0] + "." + parts[1] + "." + other[2]));
        assertRefused("INVALID_TOKEN", () -> ops.profile(sign("another-signing-key-0123456789abcdefgh", JwtTokens.ISSUER, admin)));
        assertRefused("INVALID_TOKEN", () -> ops.profile(sign(SECRET, "someone-else", admin)));
        assertRefused("INVALID_TOKEN", () -> ops.profile(new PlainJWT(claims(JwtTokens.ISSUER, admin)).serialize()));
        assertRefused("INVALID_TOKEN", () -> ops.profile("garbage"));
        assertRefused("INVALID_TOKEN", () -> ops.profile(null));
        // The forging helper itself is sound: with the right key and issuer the token is accepted
        assertEquals(admin, ops.profile(sign(SECRET, JwtTokens.ISSUER, admin)).userId());
        assertRefused("INVALID_TOKEN", () -> ops.profile(sign(SECRET, JwtTokens.ISSUER, 4242)));
    }

    @Test
    void shortSigningSecretStopsStartUp() {
        assertThrows(IllegalStateException.class, () -> new JwtTokens("too-short", 3600, clock));
    }

    @Test
    void secretsAreNotPrintedByToString() {
        newCustomer("aina");
        Login login = ops.login("aina@test.local", PASSWORD);
        assertFalse(login.toString().contains(login.accessToken()));
        assertFalse(settings().toString().contains(SECRET) || settings().toString().contains(PASSWORD));
    }

    private JWTClaimsSet claims(String issuer, int userId) {
        return new JWTClaimsSet.Builder().issuer(issuer).subject(String.valueOf(userId)).claim("role", "ADMIN")
                .expirationTime(Date.from(clock.now.plusSeconds(600))).build();
    }

    private String sign(String key, String issuer, int userId) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims(issuer, userId));
        jwt.sign(new MACSigner(key.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
