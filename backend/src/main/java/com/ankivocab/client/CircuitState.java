package com.ankivocab.client;

/** What a circuit breaker does at the moment, in plain words. */
public enum CircuitState {
    /** Calls go through (the circuit is closed). */
    OK,
    /** Too many failures: calls are refused at once (the circuit is open). */
    PAUSED,
    /** The pause is over, and the next two calls decide (the circuit is half open). */
    TESTING
}
