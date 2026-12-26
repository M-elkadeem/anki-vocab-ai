package com.ankivocab.controller;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.dto.ImportRequest;
import com.ankivocab.dto.ImportResponse;
import com.ankivocab.service.AnkiImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "6. Anki", description = "Anki has to be open on this computer")
@RestController
@RequestMapping("/api/anki")
public class AnkiController {

    private final AnkiClient anki;
    private final AnkiImportService importing;

    public AnkiController(AnkiClient anki, AnkiImportService importing) {
        this.anki = anki;
        this.importing = importing;
    }

    @Operation(summary = "List the decks in Anki")
    @GetMapping("/decks")
    public List<String> decks() {
        return anki.deckNames();
    }

    @Operation(summary = "Copy your Anki cards into this app",
            description = "Only reads from Anki. You can repeat it: cards that are already here are left out.")
    @PostMapping("/import")
    public ImportResponse importDecks(@Valid @RequestBody ImportRequest request) {
        return importing.importDecks(request);
    }
}
