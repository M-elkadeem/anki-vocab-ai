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
    FAILED;

    /** True while the user may still change the text: before a decision, and not during generation. */
    public boolean isEditable() {
        return this == NEW || this == GENERATED || this == PENDING_REVIEW || this == FAILED;
    }
}
