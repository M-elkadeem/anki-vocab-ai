package com.ankivocab.entity;

/** The part of a card that the user and the AI can change. */
public record CardText(String meaning, String exampleSentence, String wordType, String notes) {

    public boolean isComplete() {
        return meaning != null && exampleSentence != null;
    }
}
