package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** An account or role change is not allowed from the current state. */
public class InvalidStateTransitionException extends Module5Exception {

    public InvalidStateTransitionException(String errorCode, String message) {
        super(HttpStatus.CONFLICT, errorCode, message);
    }
}
