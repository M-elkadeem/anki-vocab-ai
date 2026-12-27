package com.ankivocab.service;

import com.ankivocab.entity.Card;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.repository.CardRepository;
import org.springframework.stereotype.Component;

/** Finds a card only if it belongs to the current user. */
@Component
class OwnCards {

    private final CardRepository cards;
    private final CurrentUser currentUser;

    OwnCards(CardRepository cards, CurrentUser currentUser) {
        this.cards = cards;
        this.currentUser = currentUser;
    }

    Card find(Long id) {
        return cards.findByIdAndUserId(id, currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Card", id));
    }

    /** Makes parallel requests for the same card wait. Call this first, or the status could be an old one. */
    Card lock(Long id) {
        return cards.lockByIdAndUserId(id, currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Card", id));
    }
}
