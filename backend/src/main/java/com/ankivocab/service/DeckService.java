package com.ankivocab.service;

import com.ankivocab.dto.CreateDeckRequest;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.entity.User;
import com.ankivocab.exception.NotFoundException;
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

    public DeckService(DeckRepository decks, DeckCollectionRepository collections,
                       CurrentUser currentUser, ApiMapper mapper) {
        this.decks = decks;
        this.collections = collections;
        this.currentUser = currentUser;
        this.mapper = mapper;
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

    @Transactional(readOnly = true)
    public List<DeckResponse> list() {
        return decks.findByUserIdOrderByName(currentUser.get().getId()).stream()
                .map(mapper::toResponse)
                .toList();
    }
}
