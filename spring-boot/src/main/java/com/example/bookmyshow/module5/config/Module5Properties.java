package com.example.bookmyshow.module5.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalised Module 5 configuration, bound from {@code bms.module5.*}.
 * Secrets are never given defaults here: they come from environment variables
 * (see application.properties).
 */
@Data
@ConfigurationProperties(prefix = "bms.module5")
public class Module5Properties {

    private final Jwt jwt = new Jwt();
    private final BootstrapAdmin bootstrapAdmin = new BootstrapAdmin();

    @Data
    public static class Jwt {
        /**
         * HS256 signing secret (at least 32 bytes), normally supplied through BMS_JWT_SECRET.
         * When blank, a random per-run key is generated and issued tokens stop working after a restart.
         */
        private String secret = "";

        /** Access-token lifetime in seconds (default 1 hour). */
        private long ttlSeconds = 3600;

        private String issuer = "bookmyshow-module5";
    }

    @Data
    public static class BootstrapAdmin {
        /** First ADMIN account, created at start-up only when both email and password are set (BMS_ADMIN_EMAIL / BMS_ADMIN_PASSWORD). */
        private String email = "";
        private String password = "";
        private String name = "System Administrator";
    }
}
