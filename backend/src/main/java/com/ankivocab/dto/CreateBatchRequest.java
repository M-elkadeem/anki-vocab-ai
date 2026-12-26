package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateBatchRequest(
        @Schema(example = "1")
        @NotNull
        Long deckId,

        @Schema(example = "[\"Haus\", \"Hund\", \"Brot\"]")
        @NotEmpty
        @Size(max = 100)
        List<
                @NotNull
                @Size(max = 100)
                @Pattern(regexp = TextRules.REQUIRED, message = TextRules.REQUIRED_MESSAGE)
                String> words) {
}
