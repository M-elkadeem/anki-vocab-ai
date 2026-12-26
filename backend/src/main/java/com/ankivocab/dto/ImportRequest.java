package com.ankivocab.dto;

import com.ankivocab.entity.LanguageLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;

public record ImportRequest(
        @Schema(description = "Names from GET /api/anki/decks. Leave it out to import all decks.",
                example = "[\"Lektion 7\"]")
        List<@NotNull String> ankiDecks,

        @Schema(description = "Language of the words", example = "de")
        @NotNull
        @Pattern(regexp = TextRules.LANGUAGE, message = TextRules.LANGUAGE_MESSAGE)
        String learningLanguage,

        @Schema(description = "Language of the meanings", example = "en")
        @NotNull
        @Pattern(regexp = TextRules.LANGUAGE, message = TextRules.LANGUAGE_MESSAGE)
        String meaningLanguage,

        @Schema(description = "Used for decks that this app does not have yet", example = "A1")
        @NotNull
        LanguageLevel level) {
}
