package com.ankivocab.dto;

import com.ankivocab.entity.CardStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record CardResponse(
        Long id,
        Long deckId,
        Long batchId,
        String word,
        String meaning,
        String exampleSentence,
        String wordType,
        String notes,
        CardStatus status,
        @Schema(description = "Send this back when you edit the card") long version,
        Instant createdAt) {
}
