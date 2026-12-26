package com.ankivocab.service;

import com.ankivocab.client.AnkiClient;
import com.ankivocab.client.AnkiNote;
import com.ankivocab.dto.ImportRequest;
import com.ankivocab.dto.ImportResponse;
import com.ankivocab.dto.ImportResponse.ImportedDeck;
import com.ankivocab.dto.ImportResponse.NotImported;
import com.ankivocab.entity.Batch;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.User;
import com.ankivocab.entity.WordNormalizer;
import com.ankivocab.exception.UnusableRequestException;
import com.ankivocab.repository.BatchRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardStatusHistoryRepository;
import com.ankivocab.repository.DeckRepository;
import com.ankivocab.repository.UserRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Copies existing Anki cards into the database. It only reads from Anki. */
@Service
public class AnkiImportService {

    private static final int MAX_DECK_NAME = 100;
    private static final int MAX_WORD = 100;
    private static final int MAX_MEANING = 500;
    private static final int MAX_SENTENCE = 1000;

    private final AnkiClient anki;
    private final UserRepository users;
    private final DeckRepository decks;
    private final BatchRepository batches;
    private final CardRepository cards;
    private final CardStatusHistoryRepository history;
    private final CurrentUser currentUser;
    private final TransactionTemplate transaction;

    public AnkiImportService(AnkiClient anki, UserRepository users, DeckRepository decks, BatchRepository batches,
                             CardRepository cards, CardStatusHistoryRepository history, CurrentUser currentUser,
                             PlatformTransactionManager transactions) {
        this.anki = anki;
        this.users = users;
        this.decks = decks;
        this.batches = batches;
        this.cards = cards;
        this.history = history;
        this.currentUser = currentUser;
        this.transaction = new TransactionTemplate(transactions);
    }

    public ImportResponse importDecks(ImportRequest request) {
        Long userId = currentUser.get().getId();
        List<String> existing = anki.deckNames();
        List<String> wanted = request.ankiDecks() == null || request.ankiDecks().isEmpty()
                ? existing : request.ankiDecks().stream().distinct().toList();
        for (String name : wanted) {
            if (!existing.contains(name)) {
                throw new UnusableRequestException("Anki has no deck \"" + name + "\". Its decks are: "
                        + String.join(", ", existing));
            }
        }
        // Read everything first, so that no transaction is open while Anki works.
        Map<String, List<AnkiNote>> notes = new LinkedHashMap<>();
        for (String name : wanted) {
            List<AnkiNote> inDeck = anki.notesInDeck(name);
            if (!inDeck.isEmpty()) {
                notes.put(name, inDeck);
            }
        }
        return transaction.execute(status -> {
            // A second import of the same user waits here, so that it does not create the same decks.
            User user = users.lockById(userId).orElseThrow();
            Set<Long> known = new HashSet<>(cards.findAnkiNoteIds(userId));
            List<ImportedDeck> results = new ArrayList<>();
            notes.forEach((name, inDeck) -> results.add(importDeck(name, inDeck, user, request, known)));
            return new ImportResponse(results.stream().mapToInt(ImportedDeck::imported).sum(), results);
        });
    }

    private ImportedDeck importDeck(String ankiDeck, List<AnkiNote> notes, User user, ImportRequest request,
                                    Set<Long> known) {
        Optional<Deck> ownDeck = findDeck(ankiDeck, user, request);
        if (ownDeck.isEmpty() && notes.stream().allMatch(note -> known.contains(note.id()))) {
            // For example cards that were sent from another deck. A new deck would stay empty.
            return new ImportedDeck(ankiDeck, null, null, 0, notes.size(), List.of());
        }
        Deck deck = ownDeck.orElseGet(() -> decks.save(new Deck(user, null, shorten(ankiDeck),
                request.learningLanguage(), request.meaningLanguage(), request.level())));
        if (deck.getAnkiDeck() == null) {
            deck.setAnkiDeck(ankiDeck);
        }

        Set<String> words = new HashSet<>(cards.findWords(deck.getId()));
        List<Card> imported = new ArrayList<>();
        List<NotImported> notImported = new ArrayList<>();
        int alreadyHere = 0;
        Batch batch = null;
        for (AnkiNote note : notes) {
            String word = AnkiFormat.plain(note.front());
            String problem = whyNot(note, word);
            if (known.contains(note.id()) || problem == null && words.contains(word)) {
                alreadyHere++;
            } else if (problem != null) {
                notImported.add(new NotImported(word, problem));
            } else {
                if (batch == null) {
                    batch = batches.save(new Batch(deck));
                }
                imported.add(Card.fromAnki(batch, word, AnkiFormat.readBack(note.fields().get(1)), note.id()));
                known.add(note.id());
                words.add(word);
            }
        }
        cards.saveAll(imported);
        history.saveAll(imported.stream().map(card -> new CardStatusHistory(card, null, card.getStatus())).toList());
        return new ImportedDeck(ankiDeck, deck.getId(), deck.getName(), imported.size(), alreadyHere, notImported);
    }

    /** The deck that sends its cards there, or one with the same name that is not connected yet. */
    private Optional<Deck> findDeck(String ankiDeck, User user, ImportRequest request) {
        List<Deck> own = decks.findByUserIdOrderById(user.getId()).stream()
                .filter(deck -> deck.getLearningLanguage().equals(request.learningLanguage())
                        && deck.getMeaningLanguage().equals(request.meaningLanguage()))
                .toList();
        return own.stream().filter(deck -> ankiDeck.equals(deck.getAnkiDeck())).findFirst()
                .or(() -> own.stream()
                        .filter(deck -> deck.getAnkiDeck() == null && deck.getName().equals(shorten(ankiDeck)))
                        .findFirst());
    }

    private static String whyNot(AnkiNote note, String word) {
        if (note.fields().size() != 2 || note.front().contains("{{c")) {
            return "The note type \"" + note.noteType() + "\" does not have a simple front and back";
        }
        CardText text = AnkiFormat.readBack(note.fields().get(1));
        if (word.isEmpty() || text.meaning() == null) {
            return "The front or the back has no text";
        }
        if (word.length() > MAX_WORD || text.meaning().length() > MAX_MEANING
                || text.exampleSentence() != null && text.exampleSentence().length() > MAX_SENTENCE) {
            return "The text is too long";
        }
        return null;
    }

    private static String shorten(String name) {
        String clean = WordNormalizer.normalize(name);
        return clean.length() <= MAX_DECK_NAME ? clean : clean.substring(0, MAX_DECK_NAME);
    }
}
