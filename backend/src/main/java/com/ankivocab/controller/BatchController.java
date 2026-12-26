package com.ankivocab.controller;

import com.ankivocab.dto.ApproveAllResponse;
import com.ankivocab.dto.BatchCreatedResponse;
import com.ankivocab.dto.BatchResponse;
import com.ankivocab.dto.CreateBatchRequest;
import com.ankivocab.dto.RetryResponse;
import com.ankivocab.service.BatchService;
import com.ankivocab.service.CardReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "3. Batches", description = "Lists of words submitted together")
@RestController
@RequestMapping("/api/batches")
public class BatchController {

    private final BatchService service;
    private final CardReviewService review;

    public BatchController(BatchService service, CardReviewService review) {
        this.service = service;
        this.review = review;
    }

    /** 202 Accepted: the cards are filled in the background after this answer. */
    @Operation(summary = "Submit words to a deck")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseEntity<BatchCreatedResponse> create(@Valid @RequestBody CreateBatchRequest request) {
        BatchCreatedResponse created = service.create(request);
        return ResponseEntity.accepted().location(URI.create("/api/batches/" + created.id())).body(created);
    }

    @Operation(summary = "Show the progress of a batch")
    @GetMapping("/{id}")
    public BatchResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    @Operation(summary = "Approve all good cards", description = "Leaves out cards that need you first, and says why.")
    @PostMapping("/{id}/approve-all")
    public ApproveAllResponse approveAll(@PathVariable Long id) {
        return review.approveAll(id);
    }

    @Operation(summary = "Try all failed cards and missing audio again")
    @PostMapping("/{id}/retry-all")
    public RetryResponse retryAll(@PathVariable Long id) {
        return review.retryAll(id);
    }
}
