package com.ankivocab.controller;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.PageResponse;
import com.ankivocab.dto.UpdateCardRequest;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.service.CardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "4. Cards")
@RestController
@RequestMapping("/api/cards")
public class CardController {

    private final CardService service;

    public CardController(CardService service) {
        this.service = service;
    }

    @Operation(summary = "List your cards, newest first", description = "The first page is number 0.")
    @GetMapping
    public PageResponse<CardResponse> search(
            @RequestParam(required = false) CardStatus status,
            @RequestParam(required = false) Long deckId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.search(status, deckId, page, size);
    }

    @Operation(summary = "Show one card")
    @GetMapping("/{id}")
    public CardResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    @Operation(summary = "Edit a card before it is approved")
    @PatchMapping("/{id}")
    public CardResponse update(@PathVariable Long id, @Valid @RequestBody UpdateCardRequest request) {
        return service.update(id, request);
    }
}
