package com.ankivocab.dto;

import com.ankivocab.entity.LanguageLevel;
import java.time.Instant;

public record DeckResponse(
        Long id,
        Long collectionId,
        String name,
        String learningLanguage,
        String meaningLanguage,
        LanguageLevel level,
        Instant createdAt) {
}
