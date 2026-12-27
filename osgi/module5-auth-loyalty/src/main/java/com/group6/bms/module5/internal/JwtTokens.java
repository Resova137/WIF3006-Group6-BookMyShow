package com.group6.bms.module5.internal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and checks HS256 login tokens. A token holds only the user id, role and times. The role inside it is
 * informational: permissions are always checked against the role stored in the database.
 */
final class JwtTokens {

    static final String ISSUER = "bookmyshow-module5";
    private static final int MIN_KEY_BYTES = 32;

    record Issued(String value, Instant expiresAt, long ttlSeconds) {
        @Override
        public String toString() {
            return "Issued[value=hidden, expiresAt=" + expiresAt + "]";
        }
    }

    private final byte[] key;
    private final long ttlSeconds;
    private final Clock clock;

    JwtTokens(String secret, long ttlSeconds, Clock clock) {
        if (secret == null || secret.isBlank()) {
            this.key = new byte[MIN_KEY_BYTES];
            new SecureRandom().nextBytes(this.key);
            System.out.println("[OSGi Module 5] BMS_JWT_SECRET is not set; using a random signing key, "
                    + "so users must log in again after this bundle restarts.");
        } else {
            this.key = secret.getBytes(StandardCharsets.UTF_8);
            if (key.length < MIN_KEY_BYTES) {
                throw new IllegalStateException("BMS_JWT_SECRET must be at least " + MIN_KEY_BYTES + " bytes for HS256.");
            }
        }
        if (ttlSeconds < 1) {
            throw new IllegalStateException("jwtTtlSeconds must be at least 1.");
        }
        this.ttlSeconds = ttlSeconds;
        this.clock = clock;
    }

    Issued issue(int userId, Role role) {
        Instant now = clock.instant();
        Instant expiresAt = now.plusSeconds(ttlSeconds);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(String.valueOf(userId))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .jwtID(UUID.randomUUID().toString())
                .claim("role", role.name())
                .build());
        try {
            jwt.sign(new MACSigner(key));
        } catch (JOSEException ex) {
            throw new IllegalStateException("Could not sign the login token", ex);
        }
        return new Issued(jwt.serialize(), expiresAt, ttlSeconds);
    }

    /** Returns the user id, or throws INVALID_TOKEN / TOKEN_EXPIRED. The signature is checked before any claim. */
    int verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token == null ? "" : token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(new MACVerifier(key))) {
                throw invalid();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!ISSUER.equals(claims.getIssuer()) || claims.getSubject() == null || claims.getExpirationTime() == null) {
                throw invalid();
            }
            if (!clock.instant().isBefore(claims.getExpirationTime().toInstant())) {
                throw new Module5Exception("TOKEN_EXPIRED", "Your login has expired. Please log in again.");
            }
            return Integer.parseInt(claims.getSubject());
        } catch (ParseException | JOSEException | NumberFormatException ex) {
            throw invalid();
        }
    }

    private static Module5Exception invalid() {
        return new Module5Exception("INVALID_TOKEN", "Please log in again.");
    }
}
