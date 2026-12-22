package com.example.bookmyshow.module1.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Real time plus an offset, so a demo can jump past the end of a show.
 * Only Module 1 uses it, so Module 4's seat holds and refunds are not affected.
 */
@Component
public class Module1Clock {

    private final Clock clock;
    private volatile long offsetHours = 0;

    public Module1Clock(Clock clock) {
        this.clock = clock;
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock).plusHours(offsetHours);
    }

    public ZoneId zone() {
        return clock.getZone();
    }

    public void setOffsetHours(long offsetHours) {
        this.offsetHours = offsetHours;
    }
}
