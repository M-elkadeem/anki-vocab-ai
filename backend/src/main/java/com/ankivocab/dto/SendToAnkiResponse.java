package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record SendToAnkiResponse(
        @Schema(description = "The deck in Anki") String ankiDeck,
        @Schema(description = "How many cards are in Anki now") int sent,
        @Schema(description = "Cards that are still approved but not in Anki") List<NotSent> notSent) {

    public record NotSent(Long cardId, String word, String reason) {
    }
}
