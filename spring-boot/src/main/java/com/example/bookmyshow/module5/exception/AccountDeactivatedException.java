package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** The account exists but has been deactivated. */
public class AccountDeactivatedException extends Module5Exception {

    public AccountDeactivatedException(String errorCode, String message) {
        super(HttpStatus.FORBIDDEN, errorCode, message);
    }
}
