// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.exception;

import org.springframework.http.HttpStatus;

/**
 * Module 2 business error carrying an HTTP status and a machine-readable error code.
 */
public class HallOperationsException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public HallOperationsException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public static HallOperationsException notFound(String errorCode, String message) {
        return new HallOperationsException(HttpStatus.NOT_FOUND, errorCode, message);
    }

    public static HallOperationsException badRequest(String errorCode, String message) {
        return new HallOperationsException(HttpStatus.BAD_REQUEST, errorCode, message);
    }

    public static HallOperationsException conflict(String errorCode, String message) {
        return new HallOperationsException(HttpStatus.CONFLICT, errorCode, message);
    }

    public static HallOperationsException forbidden(String errorCode, String message) {
        return new HallOperationsException(HttpStatus.FORBIDDEN, errorCode, message);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
