package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** A unique value (email, booking accrual or redemption reference) already exists. */
public class DuplicateResourceException extends Module5Exception {

    public DuplicateResourceException(String errorCode, String message) {
        super(HttpStatus.CONFLICT, errorCode, message);
    }
}
