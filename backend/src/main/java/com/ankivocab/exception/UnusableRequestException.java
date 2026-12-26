package com.ankivocab.exception;

/** Becomes 422: the request has the right form, but nothing useful can be done with it. */
public class UnusableRequestException extends RuntimeException {

    public UnusableRequestException(String message) {
        super(message);
    }
}
