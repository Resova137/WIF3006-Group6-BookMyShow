package com.example.bookmyshow.module2.enums;

/** M2.2 What a seat looks like on the seat map. */
public enum SeatState {
    AVAILABLE,
    /** A customer is in checkout (active Module 4 seat hold). */
    HELD,
    /** Sold (ShowSeat.isAvailable = false). */
    BOOKED,
    BLOCKED_MAINTENANCE,
    BLOCKED_VIP
}
