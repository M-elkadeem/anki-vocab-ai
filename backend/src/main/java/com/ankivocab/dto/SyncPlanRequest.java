package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SyncPlanRequest(
        @Schema(description = "All notes that Anki has at the moment")
        @NotNull @Size(max = 100_000) List<@NotNull @Valid ExistingNote> notes) {

    public record ExistingNote(
            @NotNull Long id,
            String deck,
            @Schema(description = "The fields in their order, as HTML") @NotEmpty List<@NotNull String> fields) {
    }
}
