package com.example.bookmyshow.module5.config;

import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Module 5 Spring Security configuration (M5.1 JWT authentication and M5.2 RBAC).
 *
 * <p>Adding Spring Security to the classpath would otherwise lock every endpoint, so two filter chains are defined:
 * <ol>
 *   <li>{@code /api/v1/module5/**}: stateless HS256 JWT bearer authentication with role checks.</li>
 *   <li>Every other path (upstream endpoints, Module 4, the static UI, Swagger and the H2 console): left open with
 *       CSRF disabled exactly as before Module 5 was added, so existing behaviour does not change. Securing those
 *       paths is a group decision outside Module 5's scope.</li>
 * </ol>
 */
@Configuration
@EnableMethodSecurity
@SecurityScheme(name = Module5SecurityConfig.BEARER_SCHEME, type = SecuritySchemeType.HTTP,
        scheme = "bearer", bearerFormat = "JWT",
        description = "Paste the accessToken returned by POST /api/v1/module5/auth/login")
public class Module5SecurityConfig {

    public static final String BEARER_SCHEME = "bearerAuth";
    private static final String MODULE5_PATHS = "/api/v1/module5/**";
    private static final Logger log = LoggerFactory.getLogger(Module5SecurityConfig.class);

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecretKey module5JwtSigningKey(Module5Properties properties) {
        String secret = properties.getJwt().getSecret();
        byte[] keyBytes;
        if (secret == null || secret.isBlank()) {
            keyBytes = new byte[32];
            new SecureRandom().nextBytes(keyBytes);
            log.warn("bms.module5.jwt.secret (BMS_JWT_SECRET) is not set; using a random per-run signing key. "
                    + "Issued tokens become invalid after a restart.");
        } else {
            keyBytes = secret.getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length < 32) {
                throw new IllegalStateException("bms.module5.jwt.secret must be at least 32 bytes for HS256.");
            }
        }
        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }

    @Bean
    public JwtEncoder module5JwtEncoder(SecretKey module5JwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(module5JwtSigningKey));
    }

    @Bean
    public JwtDecoder module5JwtDecoder(SecretKey module5JwtSigningKey, Module5Properties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(module5JwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.getJwt().getIssuer())));
        return decoder;
    }

    /**
     * Converts a validated token into an authentication using the account's CURRENT role and status from the
     * database, so a role change or deactivation takes effect immediately for tokens already issued.
     * Deliberately not a bean: Spring Boot would otherwise register any Converter bean with Spring MVC.
     */
    static final class AccountStatusJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

        private final UserAccountRepository userAccountRepository;

        AccountStatusJwtConverter(UserAccountRepository userAccountRepository) {
            this.userAccountRepository = userAccountRepository;
        }

        @Override
        public AbstractAuthenticationToken convert(Jwt jwt) {
            Integer userId;
            try {
                userId = Integer.valueOf(jwt.getSubject());
            } catch (NumberFormatException ex) {
                throw new InvalidBearerTokenException("Token subject is not a valid user id.");
            }
            UserAccount account = userAccountRepository.findById(userId)
                    .orElseThrow(() -> new InvalidBearerTokenException("Token refers to an unknown account."));
            if (!account.isActive()) {
                throw new DisabledException("Account has been deactivated.");
            }
            return new JwtAuthenticationToken(jwt,
                    account.getRole().grantedAuthorities().stream().map(SimpleGrantedAuthority::new).toList(),
                    jwt.getSubject());
        }
    }

    @Bean
    @Order(1)
    public SecurityFilterChain module5SecurityFilterChain(
            HttpSecurity http,
            JwtDecoder module5JwtDecoder,
            UserAccountRepository userAccountRepository,
            ObjectMapper objectMapper) throws Exception {
        AccountStatusJwtConverter module5JwtAuthenticationConverter = new AccountStatusJwtConverter(userAccountRepository);
        AuthenticationEntryPoint entryPoint = (request, response, ex) -> {
            boolean deactivated = ex instanceof DisabledException;
            writeError(response, objectMapper, HttpStatus.UNAUTHORIZED,
                    deactivated ? "ACCOUNT_DEACTIVATED" : "UNAUTHORIZED",
                    deactivated ? "This account has been deactivated."
                            : "Authentication is required: supply a valid Bearer token.");
        };
        AccessDeniedHandler accessDeniedHandler = (request, response, ex) ->
                writeError(response, objectMapper, HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "You do not have permission to perform this operation.");

        http.securityMatcher(MODULE5_PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/module5/auth/register", "/api/v1/module5/auth/login")
                        .permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .bearerTokenResolver(module5BearerTokenResolver())
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt.decoder(module5JwtDecoder)
                                .jwtAuthenticationConverter(module5JwtAuthenticationConverter)))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }

    /** Keeps every non-Module-5 path behaving exactly as it did before Spring Security was added. */
    @Bean
    @Order(2)
    public SecurityFilterChain openNonModule5FilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .headers(h -> h.frameOptions(f -> f.sameOrigin()))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    /** Ignores any Bearer header on the public register/login endpoints so a stale token cannot block login. */
    private static BearerTokenResolver module5BearerTokenResolver() {
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request -> request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/module5/auth/")
                ? null
                : delegate.resolve(request);
    }

    private static void writeError(HttpServletResponse response, ObjectMapper objectMapper,
                                   HttpStatus status, String errorCode, String message) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now().toString());
        body.put("status", status.value());
        body.put("errorCode", errorCode);
        body.put("message", message);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
