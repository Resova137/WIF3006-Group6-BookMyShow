package com.example.bookmyshow.module5;

import com.example.bookmyshow.module5.config.Module5Properties;
import com.example.bookmyshow.module5.config.Module5SecurityConfig;
import com.example.bookmyshow.module5.enums.Role;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.service.JwtTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import javax.crypto.SecretKey;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Unit tests for M5.1 JWT generation and validation (signature, expiry, issuer, secret strength). */
class JwtTokenServiceTest {

    private final Module5SecurityConfig config = new Module5SecurityConfig();

    private Module5Properties props(String secret, long ttlSeconds, String issuer) {
        Module5Properties p = new Module5Properties();
        p.getJwt().setSecret(secret);
        p.getJwt().setTtlSeconds(ttlSeconds);
        p.getJwt().setIssuer(issuer);
        return p;
    }

    private String issue(Module5Properties p, Role role) {
        SecretKey key = config.module5JwtSigningKey(p);
        UserAccount account = UserAccount.builder().userId(7).role(role).active(true).build();
        return new JwtTokenService(config.module5JwtEncoder(key), p).issue(account).value();
    }

    private JwtDecoder decoder(Module5Properties p) {
        return config.module5JwtDecoder(config.module5JwtSigningKey(p), p);
    }

    @Test
    void validToken_decodesWithSubjectRoleAndExpiry() {
        Module5Properties p = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");
        Jwt jwt = decoder(p).decode(issue(p, Role.ADMIN));

        assertThat(jwt.getSubject()).isEqualTo("7");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("ADMIN");
        assertThat(jwt.getExpiresAt()).isAfter(jwt.getIssuedAt());
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    void tamperedToken_isRejected() {
        Module5Properties p = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");
        String token = issue(p, Role.CUSTOMER);
        String[] parts = token.split("\\.");
        // Swap in a payload claiming a different role while keeping the original signature.
        String forgedPayload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(java.util.Base64.getUrlDecoder().decode(parts[1])).replace("CUSTOMER", "ADMIN").getBytes());
        String forged = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> decoder(p).decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenSignedWithDifferentSecret_isRejected() {
        Module5Properties signer = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");
        Module5Properties verifier = props("other-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");

        assertThatThrownBy(() -> decoder(verifier).decode(issue(signer, Role.CUSTOMER)))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void expiredToken_isRejected() {
        Module5Properties p = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");
        SecretKey key = config.module5JwtSigningKey(p);
        // Correctly signed, but expired 5 minutes ago (beyond the validator's 60-second clock-skew allowance).
        Instant now = Instant.now();
        String expired = config.module5JwtEncoder(key).encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().issuer("bookmyshow-module5").subject("7")
                        .issuedAt(now.minusSeconds(3900)).expiresAt(now.minusSeconds(300))
                        .claim("role", "CUSTOMER").build())).getTokenValue();

        assertThatThrownBy(() -> decoder(p).decode(expired))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void tokenFromAnotherIssuer_isRejected() {
        Module5Properties issuerA = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "someone-else");
        Module5Properties issuerB = props("first-secret-key-for-tests-at-least-32-bytes", 3600, "bookmyshow-module5");

        assertThatThrownBy(() -> decoder(issuerB).decode(issue(issuerA, Role.CUSTOMER)))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecret_failsFastAtStartup() {
        assertThatThrownBy(() -> config.module5JwtSigningKey(props("too-short", 3600, "x")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }
}
