package com.ankivocab.service;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.client.AnkiException;
import com.ankivocab.client.AnkiNote;
import com.ankivocab.dto.BatchCreatedResponse;
import com.ankivocab.dto.BatchCreatedResponse.InAnki;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BatchService {

    private static final Logger log = LoggerFactory.getLogger(BatchService.class);

    private final BatchRepository batches;
    private final DeckRepository decks;
    private final CardRepository cards;
    private final CardStatusHistoryRepository history;
    private final CurrentUser currentUser;
    private final ApplicationEventPublisher events;
    private final AnkiClient anki;
    private final TransactionTemplate transaction;

    public BatchService(BatchRepository batches, DeckRepository decks, CardRepository cards,
                        CardStatusHistoryRepository history, CurrentUser currentUser,
                        ApplicationEventPublisher events, AnkiClient anki,
                        PlatformTransactionManager transactions) {
        this.batches = batches;
        this.decks = decks;
        this.cards = cards;
        this.history = history;
        this.currentUser = currentUser;
        this.events = events;
        this.anki = anki;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Creates one NEW card per word. Repeated words are merged. Words that the deck or Anki already has are
     * skipped, so they cost no AI credit.
     */
    public BatchCreatedResponse create(CreateBatchRequest request) {
        Deck deck = decks.findByIdAndUserId(request.deckId(), currentUser.get().getId())
                .orElseThrow(() -> new NotFoundException("Deck", request.deckId()));

        Set<String> words = new LinkedHashSet<>();
        request.words().forEach(word -> words.add(WordNormalizer.normalize(word)));
        List<String> skipped = new ArrayList<>();
        skipExisting(deck, words, skipped);

        List<InAnki> inAnki = new ArrayList<>();
        boolean ankiChecked = true;
        try {
            // Before the transaction, so that none is open while Anki works.
            inAnki.addAll(findInAnki(words, deck.getLearningLanguage()));
        } catch (AnkiException e) {
            // Without Anki, the words can still become cards. Sending them will check again.
            log.warn("Words were not compared with Anki: {}", e.getMessage());
            ankiChecked = false;
        }
        inAnki.forEach(found -> words.remove(found.word()));

        Batch batch = transaction.execute(status -> {
            // Parallel batches for the same deck wait here for each other. A word that another one has saved
            // since the first check is skipped. Without this, the whole batch would fail.
            decks.lockById(deck.getId());
            skipExisting(deck, words, skipped);
            return save(deck, words);
        });
        log.info("Batch {} for deck {}: {} cards created, {} words skipped",
                batch.getId(), deck.getId(), words.size(), skipped.size() + inAnki.size());
        return new BatchCreatedResponse(batch.getId(), deck.getId(), words.size(), skipped, inAnki, ankiChecked);
    }

    /** Moves the words that the deck already has to the list of skipped words. */
    private void skipExisting(Deck deck, Set<String> words, List<String> skipped) {
        Set<String> existing = cards.findExistingWords(deck.getId(), words);
        words.stream().filter(existing::contains).forEach(skipped::add);
        words.removeAll(existing);
    }

    private Batch save(Deck deck, Set<String> words) {
        Batch batch = batches.save(new Batch(deck));
        for (String word : words) {
            Card card = cards.save(new Card(batch, word));
            history.save(new CardStatusHistory(card, null, card.getStatus()));
        }
        events.publishEvent(new CardsWaiting());
        return batch;
    }

    private List<InAnki> findInAnki(Set<String> words, String language) {
        if (words.isEmpty()) {
            return List.of();
        }
        WordMatcher<AnkiNote> matcher = new WordMatcher<>(language);
        anki.allNotes().forEach(note -> matcher.add(AnkiFormat.plain(note.front()), note));
        List<InAnki> found = new ArrayList<>();
        for (String word : words) {
            matcher.find(word).ifPresent(note -> found.add(
                    new InAnki(word, AnkiFormat.plain(note.front()), anki.deckOf(note).orElse(null))));
        }
        return found;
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
                batch.getId(), batch.getDeck().getId(), batch.getCreatedAt(), total, finished,
                cards.countByBatchIdAndUserIdAndStatusAndNextRetryAtNotNull(id, userId, CardStatus.FAILED), perStatus);
    }
}
