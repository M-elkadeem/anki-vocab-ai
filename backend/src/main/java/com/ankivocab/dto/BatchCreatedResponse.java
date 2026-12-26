package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record BatchCreatedResponse(
        Long id,
        Long deckId,
        @Schema(description = "How many new cards were created") int createdCards,
        @Schema(description = "Words that the deck already had") List<String> skippedWords) {
}
