package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record ApproveAllResponse(
        @Schema(description = "How many cards were approved") int approved,
        @Schema(description = "Cards that need you first") List<LeftOut> leftOut) {

    public record LeftOut(Long cardId, String word, String reason) {
    }
}
