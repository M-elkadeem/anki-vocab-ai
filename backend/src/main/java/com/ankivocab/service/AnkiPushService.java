package com.ankivocab.service;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.client.AnkiException;
import com.ankivocab.client.AnkiNote;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.SendToAnkiResponse;
import com.ankivocab.dto.SendToAnkiResponse.NotSent;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.Deck;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.DeckRepository;
import com.ankivocab.service.AnkiDelivery.Draft;
import com.ankivocab.service.AnkiDelivery.Sound;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends approved cards to Anki. Sending the same card twice is harmless: the front is always the same, so
 * Anki refuses the second note, and the card is then connected to the first one. This also repairs the case
 * that the backend stops after Anki has saved the note and before the database knows it.
 */
@Service
public class AnkiPushService {

    private final AnkiClient anki;
    private final CardRepository cards;
    private final DeckRepository decks;
    private final OwnCards ownCards;
    private final CurrentUser currentUser;
    private final AnkiDelivery delivery;
    private final ApiMapper mapper;
    private final TransactionTemplate transaction;

    public AnkiPushService(AnkiClient anki, CardRepository cards, DeckRepository decks, OwnCards ownCards,
                           CurrentUser currentUser, AnkiDelivery delivery, ApiMapper mapper,
                           PlatformTransactionManager transactions) {
        this.anki = anki;
        this.cards = cards;
        this.decks = decks;
        this.ownCards = ownCards;
        this.currentUser = currentUser;
        this.delivery = delivery;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
    }

    public CardResponse sendCard(Long cardId) {
        Deck deck = inTransaction(() -> {
            Card card = ownCards.find(cardId);
            if (!card.getStatus().canBecome(CardStatus.PUSHED)) {
                throw new ConflictException(card.getStatus() == CardStatus.PUSHED
                        ? "This card is already in Anki"
                        : "Only approved cards can be sent. This card has the status " + card.getStatus());
            }
            return decks.findById(card.getDeck().getId()).orElseThrow();
        });
        String ankiDeck = requireAnkiDeck(deck);
        String problem = send(cardId, ankiDeck, readAnki(deck));
        if (problem != null) {
            throw new ConflictException(problem);
        }
        return inTransaction(() -> mapper.toResponse(ownCards.find(cardId)));
    }

    /** Sends all approved cards of a deck. One card with a problem does not stop the others. */
    public SendToAnkiResponse sendDeck(Long deckId) {
        Long userId = currentUser.get().getId();
        Deck deck = decks.findByIdAndUserId(deckId, userId).orElseThrow(() -> new NotFoundException("Deck", deckId));
        String ankiDeck = requireAnkiDeck(deck);
        List<Card> approved = cards.findByDeckIdAndUserIdAndStatusOrderById(deckId, userId, CardStatus.APPROVED);
        List<NotSent> notSent = new ArrayList<>();
        if (!approved.isEmpty()) {
            WordMatcher<AnkiNote> inAnki = readAnki(deck);
            boolean ankiIsGone = false;
            for (Card card : approved) {
                String problem;
                try {
                    problem = ankiIsGone ? "Anki stopped answering" : send(card.getId(), ankiDeck, inAnki);
                } catch (AnkiException e) {
                    ankiIsGone = e.isUnreachable();
                    problem = e.getMessage();
                } catch (ConflictException e) {
                    problem = e.getMessage();
                }
                if (problem != null) {
                    notSent.add(new NotSent(card.getId(), card.getWord(), problem));
                }
            }
        }
        return new SendToAnkiResponse(ankiDeck, approved.size() - notSent.size(), notSent);
    }

    /** Returns null if the card is in Anki now, or else the reason why not. */
    private String send(Long cardId, String ankiDeck, WordMatcher<AnkiNote> inAnki) {
        Optional<Draft> approved = delivery.draft(cardId);
        if (approved.isEmpty()) {
            return null; // A parallel request was faster.
        }
        Draft draft = approved.get();
        Optional<AnkiNote> sameWord = inAnki.find(draft.word());
        if (sameWord.isPresent()) {
            return connectOrExplain(draft, sameWord.get());
        }
        storeSound(draft.wordSound());
        storeSound(draft.sentenceSound());
        Optional<Long> added = anki.addNote(ankiDeck, draft.front(), draft.back());
        if (added.isPresent()) {
            delivery.markAsPushed(cardId, added.get());
            return null;
        }
        // Another request added it a moment ago, for example after a double click.
        String front = AnkiFormat.plain(draft.front());
        Optional<AnkiNote> existing = anki.allNotes().stream()
                .filter(note -> AnkiFormat.plain(note.front()).equals(front))
                .findFirst();
        return existing.isPresent() ? connectOrExplain(draft, existing.get())
                : "Anki already has a card with this front";
    }

    private String connectOrExplain(Draft draft, AnkiNote note) {
        if (delivery.isSameCard(draft, note)) {
            delivery.markAsPushed(draft.cardId(), note.id());
            return null;
        }
        return AnkiDelivery.alreadyThere(note, anki.deckOf(note).orElse(null));
    }

    private void storeSound(Sound sound) {
        if (sound != null) {
            anki.storeSound(sound.file(), sound.clip().getMp3());
        }
    }

    private WordMatcher<AnkiNote> readAnki(Deck deck) {
        WordMatcher<AnkiNote> matcher = new WordMatcher<>(deck.getLearningLanguage());
        anki.allNotes().forEach(note -> matcher.add(AnkiFormat.plain(note.front()), note));
        return matcher;
    }

    private static String requireAnkiDeck(Deck deck) {
        if (deck.getAnkiDeck() == null) {
            throw new ConflictException("Choose a deck in Anki for \"" + deck.getName() + "\" first: PUT /api/decks/"
                    + deck.getId() + "/anki-deck");
        }
        return deck.getAnkiDeck();
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }
}
