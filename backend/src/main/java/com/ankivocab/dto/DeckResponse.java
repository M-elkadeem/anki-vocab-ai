package com.ankivocab.dto;

import com.ankivocab.entity.LanguageLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record DeckResponse(
        Long id,
        Long collectionId,
        String name,
        String learningLanguage,
        String meaningLanguage,
        LanguageLevel level,
        @Schema(description = "The deck in Anki that gets the approved cards") String ankiDeck,
        Instant createdAt) {
}
