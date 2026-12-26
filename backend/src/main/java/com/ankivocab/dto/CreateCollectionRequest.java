package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCollectionRequest(
        @Schema(example = "German book A1")
        @NotNull
        @Size(max = 100)
        @Pattern(regexp = TextRules.REQUIRED, message = TextRules.REQUIRED_MESSAGE)
        String name) {
}
