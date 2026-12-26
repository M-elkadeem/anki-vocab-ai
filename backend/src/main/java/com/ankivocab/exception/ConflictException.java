package com.ankivocab.exception;

/** Becomes 409: the request is valid but does not fit the current state of the data. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
