package com.ankivocab.entity;

/** Why a card needs a closer look. "Approve all" leaves these cards out. */
public enum CardProblem {
    /** The word does not seem to exist. There may be a suggestion for the correct one. */
    UNKNOWN_WORD,
    /** The text is fine, but the voice service did not work. */
    NO_AUDIO
}
