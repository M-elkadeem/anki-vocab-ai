package com.ankivocab.controller;

import com.ankivocab.dto.CollectionResponse;
import com.ankivocab.dto.CreateCollectionRequest;
import com.ankivocab.service.CollectionService;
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

@Tag(name = "1. Collections", description = "Groups of decks, for example one per book")
@RestController
@RequestMapping("/api/collections")
public class CollectionController {

    private final CollectionService service;

    public CollectionController(CollectionService service) {
        this.service = service;
    }

    @Operation(summary = "Create a collection")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionResponse create(@Valid @RequestBody CreateCollectionRequest request) {
        return service.create(request);
    }

    @Operation(summary = "List your collections")
    @GetMapping
    public List<CollectionResponse> list() {
        return service.list();
    }
}
