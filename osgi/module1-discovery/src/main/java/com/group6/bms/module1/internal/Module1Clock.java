package com.group6.bms.module1.internal;

import java.time.LocalDateTime;

/**
 * Real time plus an offset, so a demo can jump past the end of a show.
 * Only Module 1 uses it, so Module 4's seat holds and refunds are not affected.
 */
final class Module1Clock {

    private volatile long offsetHours = 0;

    LocalDateTime now() {
        return LocalDateTime.now().plusHours(offsetHours);
    }

    void setOffsetHours(long offsetHours) {
        this.offsetHours = offsetHours;
    }
}
