package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** A loyalty accrual or redemption request breaks a loyalty rule. */
public class LoyaltyValidationException extends Module5Exception {

    public LoyaltyValidationException(String errorCode, String message) {
        super(HttpStatus.BAD_REQUEST, errorCode, message);
    }
}
