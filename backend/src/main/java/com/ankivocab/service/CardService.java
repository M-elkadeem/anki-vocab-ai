package com.ankivocab.service;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.PageResponse;
import com.ankivocab.dto.StatusChangeResponse;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardStatusHistoryRepository;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reading cards. CardEditService changes the content, and CardReviewService the status. */
@Service
@Transactional(readOnly = true)
public class CardService {

    private final CardRepository cards;
    private final CardStatusHistoryRepository history;
    private final OwnCards ownCards;
    private final CurrentUser currentUser;
    private final ApiMapper mapper;

    public CardService(CardRepository cards, CardStatusHistoryRepository history, OwnCards ownCards,
                       CurrentUser currentUser, ApiMapper mapper) {
        this.cards = cards;
        this.history = history;
        this.ownCards = ownCards;
        this.currentUser = currentUser;
        this.mapper = mapper;
    }

    /** Newest cards first. A null filter means "any". */
    public PageResponse<CardResponse> search(CardStatus status, Long deckId, Long batchId, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("id").descending());
        return PageResponse.of(cards.search(currentUser.get().getId(), status, deckId, batchId, pageRequest)
                .map(mapper::toResponse));
    }

    public CardResponse get(Long id) {
        return mapper.toResponse(ownCards.find(id));
    }

    /** Oldest change first. */
    public List<StatusChangeResponse> history(Long id) {
        return history.findByCardIdOrderById(ownCards.find(id).getId()).stream()
                .map(mapper::toResponse)
                .toList();
    }
}
