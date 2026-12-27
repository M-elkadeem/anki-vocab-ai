package com.ankivocab.service;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.dto.ChooseAnkiDeckRequest;
import com.ankivocab.dto.CreateDeckRequest;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.entity.User;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.exception.UnusableRequestException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.DeckCollectionRepository;
import com.ankivocab.repository.DeckRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeckService {

    private final DeckRepository decks;
    private final DeckCollectionRepository collections;
    private final CurrentUser currentUser;
    private final ApiMapper mapper;
    private final AnkiClient anki;

    public DeckService(DeckRepository decks, DeckCollectionRepository collections,
                       CurrentUser currentUser, ApiMapper mapper, AnkiClient anki) {
        this.decks = decks;
        this.collections = collections;
        this.currentUser = currentUser;
        this.mapper = mapper;
        this.anki = anki;
    }

    @Transactional
    public DeckResponse create(CreateDeckRequest request) {
        User user = currentUser.get();
        DeckCollection collection = null;
        if (request.collectionId() != null) {
            collection = collections.findByIdAndUserId(request.collectionId(), user.getId())
                    .orElseThrow(() -> new NotFoundException("Collection", request.collectionId()));
        }
        Deck deck = new Deck(user, collection, request.name(),
                request.learningLanguage(), request.meaningLanguage(), request.level());
        return mapper.toResponse(decks.save(deck));
    }

    /** Without a transaction, because of the calls to Anki. */
    public DeckResponse chooseAnkiDeck(Long id, ChooseAnkiDeckRequest request) {
        Deck deck = decks.findByIdAndUserId(id, currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Deck", id));
        String wanted = request.ankiDeck().strip();
        if (!anki.isEnabled()) {
            // Nobody can check the name here. The script anki-sync asks before it creates a deck.
            deck.setAnkiDeck(wanted);
            return mapper.toResponse(decks.save(deck));
        }
        List<String> existing = anki.deckNames();
        // Anki does not allow "Test" next to "test", so this is the same deck.
        String name = existing.stream().filter(wanted::equalsIgnoreCase).findFirst().orElse(null);
        if (name == null) {
            if (!request.mayCreate()) {
                throw new UnusableRequestException("Anki has no deck \"" + wanted + "\". Set createNew to true to "
                        + "create it, or use one of these: " + String.join(", ", existing));
            }
            anki.createDeck(wanted);
            name = wanted;
        }
        deck.setAnkiDeck(name);
        return mapper.toResponse(decks.save(deck));
    }

    @Transactional(readOnly = true)
    public List<DeckResponse> list() {
        return decks.findByUserIdOrderByName(currentUser.get().getId()).stream()
                .map(mapper::toResponse)
                .toList();
    }
}
