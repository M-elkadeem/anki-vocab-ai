package com.ankivocab.service;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.client.AnkiException;
import com.ankivocab.client.AnkiNote;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.SendToAnkiResponse;
import com.ankivocab.dto.SendToAnkiResponse.NotSent;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.Deck;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.DeckRepository;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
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

    /** A copy of the card, so that no transaction is open while Anki works. */
    private record Draft(Long cardId, Long userId, String word, String front, String back,
                         String wordFile, byte[] wordMp3, String sentenceFile, byte[] sentenceMp3) {
    }

    private final AnkiClient anki;
    private final CardRepository cards;
    private final DeckRepository decks;
    private final OwnCards ownCards;
    private final CurrentUser currentUser;
    private final CardWorkflow workflow;
    private final ApiMapper mapper;
    private final TransactionTemplate transaction;

    public AnkiPushService(AnkiClient anki, CardRepository cards, DeckRepository decks, OwnCards ownCards,
                           CurrentUser currentUser, CardWorkflow workflow, ApiMapper mapper,
                           PlatformTransactionManager transactions) {
        this.anki = anki;
        this.cards = cards;
        this.decks = decks;
        this.ownCards = ownCards;
        this.currentUser = currentUser;
        this.workflow = workflow;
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
        Optional<Draft> approved = inTransaction(() -> {
            Card card = ownCards.find(cardId);
            if (card.getStatus() != CardStatus.APPROVED && card.getStatus() != CardStatus.PUSHED) {
                throw new ConflictException("The card is not approved any more");
            }
            return card.getStatus() == CardStatus.APPROVED ? Optional.of(toDraft(card)) : Optional.empty();
        });
        if (approved.isEmpty()) {
            return null; // A parallel request was faster.
        }
        Draft draft = approved.get();
        Optional<AnkiNote> sameWord = inAnki.find(draft.word());
        if (sameWord.isPresent()) {
            return connectOrExplain(draft, sameWord.get());
        }
        if (draft.wordMp3() != null) {
            anki.storeSound(draft.wordFile(), draft.wordMp3());
        }
        if (draft.sentenceMp3() != null) {
            anki.storeSound(draft.sentenceFile(), draft.sentenceMp3());
        }
        Optional<Long> added = anki.addNote(ankiDeck, draft.front(), draft.back());
        if (added.isPresent()) {
            markAsPushed(draft, added.get());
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
        boolean sameContent = note.fields().size() == 2
                && AnkiFormat.plain(note.front()).equals(AnkiFormat.plain(draft.front()))
                && AnkiFormat.plain(note.fields().get(1)).equals(AnkiFormat.plain(draft.back()));
        if (sameContent && !cards.existsByUserIdAndAnkiNoteIdAndIdNot(draft.userId(), note.id(), draft.cardId())) {
            markAsPushed(draft, note.id());
            return null;
        }
        return "Anki already has \"" + AnkiFormat.plain(note.front()) + "\""
                + anki.deckOf(note).map(deck -> " in the deck \"" + deck + "\"").orElse("");
    }

    private void markAsPushed(Draft draft, long noteId) {
        transaction.executeWithoutResult(status -> {
            // The lock makes a parallel request wait, so that it sees the new status.
            Card card = cards.lockById(draft.cardId()).orElseThrow();
            if (card.getStatus() != CardStatus.PUSHED) {
                workflow.move(card, CardStatus.PUSHED);
                card.setAnkiNoteId(noteId);
            }
        });
    }

    private WordMatcher<AnkiNote> readAnki(Deck deck) {
        WordMatcher<AnkiNote> matcher = new WordMatcher<>(deck.getLearningLanguage());
        anki.allNotes().forEach(note -> matcher.add(AnkiFormat.plain(note.front()), note));
        return matcher;
    }

    private static Draft toDraft(Card card) {
        byte[] wordMp3 = mp3(card.getWordAudio());
        byte[] sentenceMp3 = mp3(card.getSentenceAudio());
        String wordFile = fileName(wordMp3);
        String sentenceFile = fileName(sentenceMp3);
        return new Draft(card.getId(), card.getUser().getId(), card.getWord(),
                AnkiFormat.front(card.getWord(), wordFile), AnkiFormat.back(card.getText(), sentenceFile),
                wordFile, wordMp3, sentenceFile, sentenceMp3);
    }

    private static byte[] mp3(AudioClip clip) {
        return clip == null ? null : clip.getMp3();
    }

    /** The name comes from the content, so a file can never replace a different one in Anki. */
    private static String fileName(byte[] mp3) {
        if (mp3 == null) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(mp3);
            return "anki_vocab_ai_" + HexFormat.of().formatHex(hash, 0, 16) + ".mp3";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
