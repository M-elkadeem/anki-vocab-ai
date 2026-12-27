package com.ankivocab.dto;

import com.ankivocab.dto.SendToAnkiResponse.NotSent;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record SyncPlanResponse(
        List<NoteToAdd> toAdd,
        @Schema(description = "Cards that were in Anki already. They are PUSHED now") int alreadyThere,
        @Schema(description = "Cards that stay approved") List<NotSent> notSent) {

    public record NoteToAdd(Long cardId, String word, String ankiDeck, String front, String back,
                            List<SoundFile> sounds) {
    }

    public record SoundFile(String fileName, String url) {
    }
}
