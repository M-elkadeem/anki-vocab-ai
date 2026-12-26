package com.ankivocab.dto;

import com.ankivocab.entity.CardStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;

public record BatchResponse(
        Long id,
        Long deckId,
        Instant createdAt,
        long totalCards,
        @Schema(description = "True when no card is being worked on any more") boolean finished,
        @Schema(description = "Failed cards that are tried again automatically") long waitingForRetry,
        @Schema(description = "Number of cards per status") Map<CardStatus, Long> cardsPerStatus) {
}
