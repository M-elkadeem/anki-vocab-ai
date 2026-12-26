package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AskAiRequest(
        @Schema(description = "What the AI should change on this card", example = "Use a sentence about work")
        @NotNull
        @Size(max = 300)
        @Pattern(regexp = TextRules.REQUIRED, message = TextRules.REQUIRED_MESSAGE)
        String request) {
}
