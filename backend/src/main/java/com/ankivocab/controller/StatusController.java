package com.ankivocab.controller;

import com.ankivocab.client.Circuits;
import com.ankivocab.dto.StatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "7. Status")
@RestController
@RequestMapping("/api/status")
public class StatusController {

    private final Circuits circuits;

    public StatusController(Circuits circuits) {
        this.circuits = circuits;
    }

    @Operation(summary = "Show whether the AI service and Anki are paused after failures")
    @GetMapping
    public StatusResponse get() {
        return new StatusResponse(circuits.aiTextState(), circuits.aiAudioState(), circuits.ankiState());
    }
}
