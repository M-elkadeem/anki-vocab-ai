package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Fields that are left out stay as they are. An empty text clears the field.")
public record UpdateCardRequest(
        @Schema(description = "The version you got when you loaded the card", example = "3")
        @NotNull
        Long version,

        @Schema(example = "house")
        @Size(max = 500)
        @Pattern(regexp = TextRules.OPTIONAL, message = TextRules.OPTIONAL_MESSAGE)
        String meaning,

        @Schema(example = "Das Haus ist groß.")
        @Size(max = 1000)
        @Pattern(regexp = TextRules.OPTIONAL, message = TextRules.OPTIONAL_MESSAGE)
        String exampleSentence,

        @Schema(example = "noun")
        @Size(max = 30)
        @Pattern(regexp = TextRules.OPTIONAL, message = TextRules.OPTIONAL_MESSAGE)
        String wordType,

        @Schema(example = "das Haus, die Häuser")
        @Size(max = 1000)
        @Pattern(regexp = TextRules.OPTIONAL, message = TextRules.OPTIONAL_MESSAGE)
        String notes) {
}
