package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record ImportResponse(
        @Schema(description = "How many cards are new in this app") int imported,
        @Schema(description = "One entry per Anki deck that has cards") List<ImportedDeck> decks) {

    public record ImportedDeck(
            String ankiDeck,
            @Schema(description = "The deck in this app. Empty if there was nothing to import and no deck yet") Long deckId,
            String deckName,
            int imported,
            @Schema(description = "Cards that this app already had") int alreadyHere,
            List<NotImported> notImported) {
    }

    public record NotImported(String front, String reason) {
    }
}
