package com.ankivocab.controller;

import com.ankivocab.dto.CreateDeckRequest;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.service.DeckService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "2. Decks")
@RestController
@RequestMapping("/api/decks")
public class DeckController {

    private final DeckService service;

    public DeckController(DeckService service) {
        this.service = service;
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
}
