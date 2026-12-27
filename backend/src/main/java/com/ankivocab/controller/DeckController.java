package com.ankivocab.controller;

import com.ankivocab.dto.ApproveAllResponse;
import com.ankivocab.dto.ApproveCardsRequest;
import com.ankivocab.dto.ChooseAnkiDeckRequest;
import com.ankivocab.dto.CreateDeckRequest;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.dto.RetryResponse;
import com.ankivocab.dto.SendToAnkiResponse;
import com.ankivocab.service.AnkiPushService;
import com.ankivocab.service.CardReviewService;
import com.ankivocab.service.DeckService;
import com.ankivocab.service.IdempotentRequests;
import com.ankivocab.service.IdempotentRequests.Answer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "2. Decks")
@RestController
@RequestMapping("/api/decks")
public class DeckController {

    private final DeckService service;
    private final AnkiPushService push;
    private final CardReviewService review;
    private final IdempotentRequests requests;

    public DeckController(DeckService service, AnkiPushService push, CardReviewService review,
                          IdempotentRequests requests) {
        this.service = service;
        this.push = push;
        this.review = review;
        this.requests = requests;
    }

    @Operation(summary = "Create a deck, with or without a collection")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DeckResponse create(@Valid @RequestBody CreateDeckRequest request) {
        return service.create(request);
    }

    @Operation(summary = "List your decks")
    @GetMapping
    public List<DeckResponse> list() {
        return service.list();
    }

    @Operation(summary = "Choose the deck in Anki that gets the approved cards",
            description = "Use a name from GET /api/anki/decks, or set createNew to true for a new deck.")
    @PutMapping("/{deckId}/anki-deck")
    public DeckResponse chooseAnkiDeck(@PathVariable Long deckId, @Valid @RequestBody ChooseAnkiDeckRequest request) {
        return service.chooseAnkiDeck(deckId, request);
    }

    @Operation(summary = "Approve all good cards of this deck",
            description = "Leaves out cards that need you first, and says why. Without cardIds, it takes all cards.")
    @PostMapping("/{deckId}/approve-all")
    public ApproveAllResponse approveAll(@PathVariable Long deckId,
                                         @Valid @RequestBody(required = false) ApproveCardsRequest request) {
        return review.approveAllOfDeck(deckId, request == null ? null : request.cardIds());
    }

    @Operation(summary = "Try all failed cards and missing audio of this deck again")
    @PostMapping("/{deckId}/retry-all")
    public RetryResponse retryAll(@PathVariable Long deckId) {
        return review.retryAllOfDeck(deckId);
    }

    @Operation(summary = "Send all approved cards of this deck to Anki")
    @PostMapping("/{deckId}/send-to-anki")
    public ResponseEntity<SendToAnkiResponse> sendToAnki(
            @PathVariable Long deckId,
            @Parameter(description = "Optional. Send the same value again to repeat a request safely")
            @RequestHeader(name = "Idempotency-Key", required = false)
            @Size(min = 1, max = 100) @Pattern(regexp = "[\\x21-\\x7e]*", message = "must not contain spaces")
            String idempotencyKey) {
        Answer<SendToAnkiResponse> answer = requests.run(idempotencyKey, "send deck to Anki", deckId, SendToAnkiResponse.class,
                () -> push.sendDeck(deckId));
        return ResponseEntity.ok()
                .header("Idempotency-Replayed", String.valueOf(answer.repeated()))
                .body(answer.body());
    }
}
