package com.ankivocab.service;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.PageResponse;
import com.ankivocab.dto.UpdateCardRequest;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.CardRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CardService {

    private final CardRepository cards;
    private final CurrentUser currentUser;
    private final ApiMapper mapper;

    public CardService(CardRepository cards, CurrentUser currentUser, ApiMapper mapper) {
        this.cards = cards;
        this.currentUser = currentUser;
        this.mapper = mapper;
    }

    /** Newest cards first. A null status or deckId means "any". */
    @Transactional(readOnly = true)
    public PageResponse<CardResponse> search(CardStatus status, Long deckId, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("id").descending());
        return PageResponse.of(
                cards.search(currentUser.get().getId(), status, deckId, pageRequest).map(mapper::toResponse));
    }

    @Transactional(readOnly = true)
    public CardResponse get(Long id) {
        return mapper.toResponse(find(id));
    }

    @Transactional
    public CardResponse update(Long id, UpdateCardRequest request) {
        Card card = find(id);
        if (!card.getStatus().isEditable()) {
            throw new ConflictException("A card with status " + card.getStatus() + " can no longer be edited");
        }
        // Catches an edit based on an old copy. @Version catches two edits in the same instant.
        if (card.getVersion() != request.version()) {
            throw new ConflictException(
                    "This card was changed in the meantime. Load it again and repeat your change");
        }
        card.editContent(
                newValue(request.meaning(), card.getMeaning()),
                newValue(request.exampleSentence(), card.getExampleSentence()),
                newValue(request.wordType(), card.getWordType()),
                newValue(request.notes(), card.getNotes()));
        // Flush now, so that the response contains the new version number.
        return mapper.toResponse(cards.saveAndFlush(card));
    }

    private Card find(Long id) {
        return cards.findByIdAndUserId(id, currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Card", id));
    }

    /** A missing value keeps the old text, and a blank one clears it. */
    private static String newValue(String requested, String current) {
        if (requested == null) {
            return current;
        }
        return requested.isBlank() ? null : requested.strip();
    }
}
