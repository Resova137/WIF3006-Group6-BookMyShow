package com.group6.bms.module5.internal;

import java.time.Clock;

/** Start-up settings. A plain class, not a record, so toString() can never print the secrets. */
final class Module5Settings {

    String jdbcUrl;
    /** HS256 key text (at least 32 bytes). Blank means a random key is used until the bundle restarts. */
    String jwtSecret = "";
    long jwtTtlSeconds = 3600;
    /** The first ADMIN account is created only when both of these are set. */
    String adminEmail = "";
    String adminPassword = "";
    Clock clock = Clock.systemDefaultZone();

    @Override
    public String toString() {
        return "Module5Settings[jwtTtlSeconds=" + jwtTtlSeconds + ", secrets hidden]";
    }
}
