package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record BatchCreatedResponse(
        Long id,
        Long deckId,
        @Schema(description = "How many new cards were created") int createdCards,
        @Schema(description = "Words that this deck in the app already had") List<String> skippedWords,
        @Schema(description = "Words that Anki already has. They are skipped too") List<InAnki> alreadyInAnki,
        @Schema(description = "False if Anki was closed, so that nobody could look there") boolean ankiChecked) {

    public record InAnki(String word, @Schema(description = "The front of the card in Anki") String ankiWord,
                         String ankiDeck) {
    }
}
