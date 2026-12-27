package com.ankivocab.controller;

import com.ankivocab.dto.AskAiRequest;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.PageResponse;
import com.ankivocab.dto.StatusChangeResponse;
import com.ankivocab.dto.UpdateCardRequest;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.service.AnkiPushService;
import com.ankivocab.service.CardEditService;
import com.ankivocab.service.CardReviewService;
import com.ankivocab.service.CardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "4. Cards")
@RestController
@RequestMapping("/api/cards")
public class CardController {

    private final CardService service;
    private final CardEditService editing;
    private final CardReviewService review;
    private final AnkiPushService push;

    public CardController(CardService service, CardEditService editing, CardReviewService review,
                          AnkiPushService push) {
        this.service = service;
        this.editing = editing;
        this.review = review;
        this.push = push;
    }

    @Operation(summary = "List your cards, newest first", description = "The first page is number 0.")
    @GetMapping
    public PageResponse<CardResponse> search(
            @Parameter(description = "One or several. Leave it out for all cards.")
            @RequestParam(required = false) Set<CardStatus> status,
            @RequestParam(required = false) Long deckId,
            @RequestParam(required = false) Long batchId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.search(status, deckId, batchId, page, size);
    }

    @Operation(summary = "Show one card")
    @GetMapping("/{id}")
    public CardResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    @Operation(summary = "Show every status the card had")
    @GetMapping("/{id}/history")
    public List<StatusChangeResponse> history(@PathVariable Long id) {
        return service.history(id);
    }

    @Operation(summary = "Edit a card by hand", description = "A new sentence also gets new audio.")
    @PatchMapping("/{id}")
    public CardResponse update(@PathVariable Long id, @Valid @RequestBody UpdateCardRequest request) {
        return editing.update(id, request);
    }

    @Operation(summary = "Let the AI write a new version")
    @PostMapping("/{id}/new-version")
    public CardResponse newVersion(@PathVariable Long id) {
        return editing.writeNewVersion(id);
    }

    @Operation(summary = "Tell the AI what to change",
            description = "Works on the current text, so you can repeat it until you like the card.")
    @PostMapping("/{id}/ask-ai")
    public CardResponse askAi(@PathVariable Long id, @Valid @RequestBody AskAiRequest request) {
        return editing.askAi(id, request.request());
    }

    @Operation(summary = "Undo the last change of the text")
    @PostMapping("/{id}/undo")
    public CardResponse undo(@PathVariable Long id) {
        return editing.undo(id);
    }

    @Operation(summary = "Approve a card")
    @PostMapping("/{id}/approve")
    public CardResponse approve(@PathVariable Long id) {
        return review.approve(id);
    }

    @Operation(summary = "Reject a card")
    @PostMapping("/{id}/reject")
    public CardResponse reject(@PathVariable Long id) {
        return review.reject(id);
    }

    @Operation(summary = "Send one approved card to Anki")
    @PostMapping("/{id}/send-to-anki")
    public CardResponse sendToAnki(@PathVariable Long id) {
        return push.sendCard(id);
    }

    @Operation(summary = "Take back an approval or a rejection")
    @PostMapping("/{id}/reopen")
    public CardResponse reopen(@PathVariable Long id) {
        return review.reopen(id);
    }

    @Operation(summary = "Use the suggested word instead of the misspelled one")
    @PostMapping("/{id}/accept-suggestion")
    public CardResponse acceptSuggestion(@PathVariable Long id) {
        return review.acceptSuggestion(id);
    }

    @Operation(summary = "Try a failed card or missing audio again")
    @PostMapping("/{id}/retry")
    public CardResponse retry(@PathVariable Long id) {
        return review.retry(id);
    }
}
