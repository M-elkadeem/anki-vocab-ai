package com.ankivocab.entity;

import java.util.Set;

/** The life of a card, and which status can follow which. */
public enum CardStatus {
    /** Waiting for a background worker. */
    NEW,
    /** A worker is asking the AI for the text. */
    GENERATING,
    /** The text is saved, and the audio is being made. */
    GENERATED,
    /** Waiting for the user. */
    PENDING_REVIEW,
    APPROVED,
    /** In Anki: sent there, or imported from there. */
    PUSHED,
    REJECTED,
    FAILED;

    public boolean canBecome(CardStatus next) {
        return next().contains(next);
    }

    private Set<CardStatus> next() {
        return switch (this) {
            case NEW -> Set.of(GENERATING);
            // Back to NEW: the backend was stopped in the middle of the work.
            case GENERATING -> Set.of(GENERATED, PENDING_REVIEW, FAILED, NEW);
            case GENERATED -> Set.of(PENDING_REVIEW, FAILED, NEW);
            case PENDING_REVIEW -> Set.of(APPROVED, REJECTED, NEW);
            case FAILED -> Set.of(NEW, PENDING_REVIEW, REJECTED);
            case APPROVED -> Set.of(PUSHED, PENDING_REVIEW);
            case REJECTED -> Set.of(PENDING_REVIEW);
            case PUSHED -> Set.of();
        };
    }

    /** True while the user may change the text: not during generation, and not after a decision. */
    public boolean isEditable() {
        return this == PENDING_REVIEW || this == FAILED;
    }

    /** True while the backend still works on the card. */
    public boolean isInProgress() {
        return this == NEW || this == GENERATING || this == GENERATED;
    }
}
