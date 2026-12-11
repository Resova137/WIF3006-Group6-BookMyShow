package com.example.bookmyshow.module4.exception;

public class SimulatedPaymentDeclinedException extends RuntimeException {
    private final String errorCode;

    public SimulatedPaymentDeclinedException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
