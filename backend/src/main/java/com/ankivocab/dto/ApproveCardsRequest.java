package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ApproveCardsRequest(
        @Schema(description = "Optional. Only these cards, so that nobody approves a card that was never on the screen.",
                example = "[1, 2]")
        @Size(max = 1000)
        List<@NotNull Long> cardIds) {
}
