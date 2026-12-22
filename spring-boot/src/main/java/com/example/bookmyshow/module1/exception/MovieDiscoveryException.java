package com.example.bookmyshow.module1.exception;

import org.springframework.http.HttpStatus;

/** Module 1 business error with an HTTP status and an error code. */
public class MovieDiscoveryException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public MovieDiscoveryException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
