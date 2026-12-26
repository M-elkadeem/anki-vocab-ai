package com.ankivocab.dto;

import com.ankivocab.entity.LanguageLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateDeckRequest(
        @Schema(example = "Lektion 7")
        @NotNull
        @Size(max = 100)
        @Pattern(regexp = TextRules.REQUIRED, message = TextRules.REQUIRED_MESSAGE)
        String name,

        @Schema(description = "Optional. Leave it out for a deck without a collection.", example = "1")
        Long collectionId,

        @Schema(description = "Language of the words", example = "de")
        @NotNull
        @Pattern(regexp = TextRules.LANGUAGE, message = TextRules.LANGUAGE_MESSAGE)
        String learningLanguage,

        @Schema(description = "Language of the meanings", example = "en")
        @NotNull
        @Pattern(regexp = TextRules.LANGUAGE, message = TextRules.LANGUAGE_MESSAGE)
        String meaningLanguage,

        @Schema(example = "A1")
        @NotNull
        LanguageLevel level) {
}
