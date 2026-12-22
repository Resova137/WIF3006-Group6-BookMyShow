package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.module5.config.Module5Properties;
import com.example.bookmyshow.module5.model.UserAccount;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Issues HS256-signed access tokens (M5.1). The token carries only the user id (subject), role and timing claims;
 * no email, password or other personal data. Validation is done by the {@link JwtDecoder} bean, and the role used
 * for authorisation is always re-read from the database.
 */
@Service
public class JwtTokenService {

    private final JwtEncoder jwtEncoder;
    private final Module5Properties properties;
    public JwtTokenService(JwtEncoder jwtEncoder, Module5Properties properties) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
    }

    public IssuedToken issue(UserAccount account) {
        // System time rather than the injectable application Clock, because JwtTimestampValidator checks system time.
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(properties.getJwt().getTtlSeconds());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.getJwt().getIssuer())
                .subject(String.valueOf(account.getUserId()))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("role", account.getRole().name())
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new IssuedToken(token, expiresAt, properties.getJwt().getTtlSeconds());
    }

    public record IssuedToken(String value, Instant expiresAt, long ttlSeconds) {
    }
}
