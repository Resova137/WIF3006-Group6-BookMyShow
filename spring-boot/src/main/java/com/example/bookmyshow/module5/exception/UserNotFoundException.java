package com.example.bookmyshow.module5.exception;

import org.springframework.http.HttpStatus;

/** No Module 5 account or upstream user exists for the given id. */
public class UserNotFoundException extends Module5Exception {

    public UserNotFoundException(String errorCode, String message) {
        super(HttpStatus.NOT_FOUND, errorCode, message);
    }
}
