package com.ankivocab.dto;

import jakarta.validation.constraints.NotNull;

public record SyncResultRequest(@NotNull Long cardId, @NotNull Long ankiNoteId) {
}
