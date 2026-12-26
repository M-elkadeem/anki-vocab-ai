package com.ankivocab.entity;

/** The life of a card. Which moves are allowed is decided by the workflow in Phase 6. */
public enum CardStatus {
    NEW,
    GENERATING,
    GENERATED,
    PENDING_REVIEW,
    APPROVED,
    PUSHED,
    REJECTED,
    FAILED
}
