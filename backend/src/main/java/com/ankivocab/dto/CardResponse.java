package com.ankivocab.dto;

import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record CardResponse(
        Long id,
        Long deckId,
        Long batchId,
        String word,
        String meaning,
        String exampleSentence,
        String wordType,
        String notes,
        @Schema(description = "Open it in a new browser tab to listen. Valid for one hour.") String wordAudioUrl,
        @Schema(description = "Open it in a new browser tab to listen. Valid for one hour.") String sentenceAudioUrl,
        CardStatus status,
        @Schema(description = "Look at this before you approve. Empty if everything is fine.") CardProblem problem,
        @Schema(description = "The word you probably meant") String suggestion,
        @Schema(description = "Why the card could not be made") String failureReason,
        @Schema(description = "How often it failed in a row") int failedAttempts,
        @Schema(description = "When it is tried again automatically. Empty if only you can retry it")
        Instant nextRetryAt,
        @Schema(description = "How often the AI can still change this card") int aiChangesLeft,
        @Schema(description = "True if the last change of the text can be undone") boolean canUndo,
        @Schema(description = "The number of the note in Anki") Long ankiNoteId,
        @Schema(description = "Send this back when you edit the card") long version,
        Instant createdAt) {
}
