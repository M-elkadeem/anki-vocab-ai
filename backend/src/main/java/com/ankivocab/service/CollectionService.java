package com.ankivocab.service;

import com.ankivocab.dto.CollectionResponse;
import com.ankivocab.dto.CreateCollectionRequest;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.DeckCollectionRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CollectionService {

    private final DeckCollectionRepository collections;
    private final CurrentUser currentUser;
    private final ApiMapper mapper;

    public CollectionService(DeckCollectionRepository collections, CurrentUser currentUser, ApiMapper mapper) {
        this.collections = collections;
        this.currentUser = currentUser;
        this.mapper = mapper;
    }

    @Transactional
    public CollectionResponse create(CreateCollectionRequest request) {
        return mapper.toResponse(collections.save(new DeckCollection(currentUser.get(), request.name())));
    }

    @Transactional(readOnly = true)
    public List<CollectionResponse> list() {
        return collections.findByUserIdOrderByName(currentUser.get().getId()).stream()
                .map(mapper::toResponse)
                .toList();
    }
}
