package com.ankivocab.exception;

/** Becomes 404. Also used for data of another user, so nobody learns that it exists. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String what, Long id) {
        super(what + " " + id + " was not found");
    }
}
