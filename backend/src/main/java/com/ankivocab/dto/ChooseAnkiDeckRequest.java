package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChooseAnkiDeckRequest(
        @Schema(description = "A name from GET /api/anki/decks, or a new one", example = "Test")
        @NotNull
        @Size(max = 200)
        @Pattern(regexp = TextRules.REQUIRED, message = TextRules.REQUIRED_MESSAGE)
        String ankiDeck,

        @Schema(description = "Set this to true if Anki does not have the deck yet", example = "false")
        Boolean createNew) {

    /** Leaving it out means false. */
    public boolean mayCreate() {
        return Boolean.TRUE.equals(createNew);
    }
}
