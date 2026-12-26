package com.ankivocab.dto;

import com.ankivocab.entity.CardStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record StatusChangeResponse(
        @Schema(description = "Empty for the first entry") CardStatus oldStatus,
        CardStatus newStatus,
        Instant changedAt) {
}
