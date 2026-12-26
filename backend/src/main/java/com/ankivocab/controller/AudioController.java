package com.ankivocab.controller;

import com.ankivocab.service.AudioService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "5. Audio")
@RestController
@RequestMapping("/api/audio")
public class AudioController {

    private final AudioService service;

    public AudioController(AudioService service) {
        this.service = service;
    }

    @Operation(summary = "Play a sound", description = "Use the audio links of a card. They work without a login.")
    @SecurityRequirements
    @GetMapping(value = "/{token}", produces = "audio/mpeg")
    public ResponseEntity<Resource> play(@PathVariable String token) {
        return ResponseEntity.ok()
                .contentType(MediaType.valueOf("audio/mpeg"))
                .body(new ByteArrayResource(service.mp3(token)));
    }
}
