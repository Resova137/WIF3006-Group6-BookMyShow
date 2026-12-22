package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/**
 * Base class for Module 5 business errors. Each carries a stable error code and the HTTP status that
 * {@link Module5ExceptionHandler} returns. Peer modules calling the {@code AuthLoyaltyService} contract
 * receive these as ordinary runtime exceptions (Module 4 maps them to LOYALTY_REDEMPTION_FAILED).
 */
public class Module5Exception extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public Module5Exception(HttpStatus status, String errorCode, String message) {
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
