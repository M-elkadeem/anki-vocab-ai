package com.ankivocab.service;

import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.repository.CardStatusHistoryRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The only place that changes the status of a card: it checks the move and writes the history. */
@Component
public class CardWorkflow {

    private final CardStatusHistoryRepository history;
    private final ApplicationEventPublisher events;

    public CardWorkflow(CardStatusHistoryRepository history, ApplicationEventPublisher events) {
        this.history = history;
        this.events = events;
    }

    /** MANDATORY: the status and its history entry must be saved together, in the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void move(Card card, CardStatus next) {
        CardStatus current = card.getStatus();
        if (!current.canBecome(next)) {
            throw new ConflictException("A card with status " + current + " cannot become " + next);
        }
        card.setStatus(next);
        card.setNextRetryAt(null);
        history.save(new CardStatusHistory(card, current, next));
        if (next == CardStatus.NEW) {
            events.publishEvent(new CardsWaiting());
        }
    }
}
