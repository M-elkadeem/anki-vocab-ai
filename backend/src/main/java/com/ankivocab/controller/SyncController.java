package com.ankivocab.controller;

import com.ankivocab.dto.SyncPlanRequest;
import com.ankivocab.dto.SyncPlanResponse;
import com.ankivocab.dto.SyncResultRequest;
import com.ankivocab.service.AnkiSyncService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "8. Sync script", description = "Used by anki-sync/anki_sync.py, not by hand")
@RestController
@RequestMapping("/api/sync")
public class SyncController {

    private final AnkiSyncService service;

    public SyncController(AnkiSyncService service) {
        this.service = service;
    }

    @Operation(summary = "Compare the approved cards with the notes in Anki")
    @PostMapping("/plan")
    public SyncPlanResponse plan(@Valid @RequestBody SyncPlanRequest request) {
        return service.plan(request);
    }

    @Operation(summary = "Report that a card was added to Anki")
    @PostMapping("/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void result(@Valid @RequestBody SyncResultRequest request) {
        service.saveResult(request);
    }
}
