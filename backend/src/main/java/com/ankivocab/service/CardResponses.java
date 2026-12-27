package com.ankivocab.service;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.entity.Card;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.CardSnapshotRepository;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

/** Builds the answer for a card. Whether a change can be undone is not part of the card itself. */
@Component
public class CardResponses {

    private final ApiMapper mapper;
    private final CardSnapshotRepository snapshots;

    public CardResponses(ApiMapper mapper, CardSnapshotRepository snapshots) {
        this.mapper = mapper;
        this.snapshots = snapshots;
    }

    public CardResponse of(Card card) {
        return of(card, snapshots.findCardsWithSnapshots(List.of(card.getId())));
    }

    /** One query for the whole page, not one per card. */
    public Page<CardResponse> of(Page<Card> page) {
        Set<Long> changed = snapshots.findCardsWithSnapshots(page.map(Card::getId).getContent());
        return page.map(card -> of(card, changed));
    }

    private CardResponse of(Card card, Set<Long> changed) {
        return mapper.toResponse(card, card.getStatus().isEditable() && changed.contains(card.getId()));
    }
}
