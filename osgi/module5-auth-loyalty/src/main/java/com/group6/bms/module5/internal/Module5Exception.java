package com.group6.bms.module5.internal;

/** Business rule failure. The message starts with a stable code ("CODE: text"), like the other OSGi modules. */
class Module5Exception extends RuntimeException {

    private final String code;

    Module5Exception(String code, String message) {
        super(code + ": " + message);
        this.code = code;
    }

    String code() {
        return code;
    }
}
