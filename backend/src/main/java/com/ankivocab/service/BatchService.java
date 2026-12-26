package com.ankivocab.service;

import com.ankivocab.dto.BatchCreatedResponse;
import com.ankivocab.dto.BatchResponse;
import com.ankivocab.dto.CreateBatchRequest;
import com.ankivocab.entity.Batch;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.WordNormalizer;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.repository.BatchRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardStatusHistoryRepository;
import com.ankivocab.repository.DeckRepository;
import com.ankivocab.repository.StatusCount;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BatchService {

    private static final Logger log = LoggerFactory.getLogger(BatchService.class);

    private final BatchRepository batches;
    private final DeckRepository decks;
    private final CardRepository cards;
    private final CardStatusHistoryRepository history;
    private final CurrentUser currentUser;
    private final ApplicationEventPublisher events;

    public BatchService(BatchRepository batches, DeckRepository decks, CardRepository cards,
                        CardStatusHistoryRepository history, CurrentUser currentUser,
                        ApplicationEventPublisher events) {
        this.batches = batches;
        this.decks = decks;
        this.cards = cards;
        this.history = history;
        this.currentUser = currentUser;
        this.events = events;
    }

    /** Creates one NEW card per word. Repeated words are merged, and words the deck has are skipped. */
    @Transactional
    public BatchCreatedResponse create(CreateBatchRequest request) {
        Deck deck = decks.findByIdAndUserId(request.deckId(), currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Deck", request.deckId()));

        Set<String> words = new LinkedHashSet<>();
        request.words().forEach(word -> words.add(WordNormalizer.normalize(word)));
        Set<String> existing = cards.findExistingWords(deck.getId(), words);

        Batch batch = batches.save(new Batch(deck));
        List<String> skipped = new ArrayList<>();
        for (String word : words) {
            if (existing.contains(word)) {
                skipped.add(word);
            } else {
                Card card = cards.save(new Card(batch, word));
                history.save(new CardStatusHistory(card, null, card.getStatus()));
            }
        }

        events.publishEvent(new CardsWaiting());

        int created = words.size() - skipped.size();
        log.info("Batch {} for deck {}: {} cards created, {} words skipped",
                batch.getId(), deck.getId(), created, skipped.size());
        return new BatchCreatedResponse(batch.getId(), deck.getId(), created, skipped);
    }

    @Transactional(readOnly = true)
    public BatchResponse get(Long id) {
        Long userId = currentUser.get().getId();
        Batch batch = batches.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NotFoundException("Batch", id));

        Map<CardStatus, Long> perStatus = new EnumMap<>(CardStatus.class);
        for (CardStatus status : CardStatus.values()) {
            perStatus.put(status, 0L);
        }
        for (StatusCount count : cards.countByStatus(id, userId)) {
            perStatus.put(count.status(), count.count());
        }
        long total = perStatus.values().stream().mapToLong(Long::longValue).sum();
        boolean finished = perStatus.entrySet().stream()
                .noneMatch(entry -> entry.getKey().isInProgress() && entry.getValue() > 0);
        return new BatchResponse(
                batch.getId(), batch.getDeck().getId(), batch.getCreatedAt(), total, finished, perStatus);
    }
}
