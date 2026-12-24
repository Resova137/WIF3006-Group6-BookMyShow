package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** Login failed; the message never reveals whether the email exists. */
public class InvalidCredentialsException extends Module5Exception {

    public InvalidCredentialsException(String errorCode, String message) {
        super(HttpStatus.UNAUTHORIZED, errorCode, message);
    }
}
