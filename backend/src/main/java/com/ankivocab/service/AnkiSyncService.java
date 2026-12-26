package com.ankivocab.service;

import com.ankivocab.client.AnkiNote;
import com.ankivocab.dto.SendToAnkiResponse.NotSent;
import com.ankivocab.dto.SyncPlanRequest;
import com.ankivocab.dto.SyncPlanResponse;
import com.ankivocab.dto.SyncPlanResponse.NoteToAdd;
import com.ankivocab.dto.SyncPlanResponse.SoundFile;
import com.ankivocab.dto.SyncResultRequest;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.Deck;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.DeckRepository;
import com.ankivocab.security.AudioLinks;
import com.ankivocab.service.AnkiDelivery.Draft;
import com.ankivocab.service.AnkiDelivery.Sound;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The server side of the script anki-sync. A server on the internet cannot reach Anki on the user's computer,
 * so the script there reads Anki and asks what to add. All decisions are made here, and the script stays simple.
 */
@Service
public class AnkiSyncService {

    private record InAnki(AnkiNote note, String deck) {
    }

    private final CardRepository cards;
    private final DeckRepository decks;
    private final AnkiDelivery delivery;
    private final AudioLinks links;
    private final CurrentUser currentUser;

    public AnkiSyncService(CardRepository cards, DeckRepository decks, AnkiDelivery delivery, AudioLinks links,
                           CurrentUser currentUser) {
        this.cards = cards;
        this.decks = decks;
        this.delivery = delivery;
        this.links = links;
        this.currentUser = currentUser;
    }

    /** Compares all approved cards with the notes in Anki. */
    public SyncPlanResponse plan(SyncPlanRequest request) {
        List<NoteToAdd> toAdd = new ArrayList<>();
        List<NotSent> notSent = new ArrayList<>();
        int alreadyThere = 0;
        Long userId = currentUser.get().getId();
        for (Deck deck : decks.findByUserIdOrderById(userId)) {
            List<Card> approved = cards.findByDeckIdAndUserIdAndStatusOrderById(deck.getId(), userId, CardStatus.APPROVED);
            if (approved.isEmpty()) {
                continue;
            }
            WordMatcher<InAnki> inAnki = new WordMatcher<>(deck.getLearningLanguage());
            request.notes().forEach(note -> inAnki.add(AnkiFormat.plain(note.fields().getFirst()),
                    new InAnki(new AnkiNote(note.id(), "", note.fields(), List.of()), note.deck())));
            for (Card card : approved) {
                if (deck.getAnkiDeck() == null) {
                    notSent.add(new NotSent(card.getId(), card.getWord(),
                            "No deck in Anki is chosen for \"" + deck.getName() + "\""));
                    continue;
                }
                Optional<Draft> draft = delivery.draft(card.getId());
                if (draft.isEmpty()) {
                    continue;
                }
                Optional<InAnki> same = inAnki.find(card.getWord());
                if (same.isEmpty()) {
                    toAdd.add(toNote(draft.get(), deck.getAnkiDeck()));
                } else if (delivery.isSameCard(draft.get(), same.get().note())) {
                    delivery.markAsPushed(card.getId(), same.get().note().id());
                    alreadyThere++;
                } else {
                    notSent.add(new NotSent(card.getId(), card.getWord(),
                            AnkiDelivery.alreadyThere(same.get().note(), same.get().deck())));
                }
            }
        }
        return new SyncPlanResponse(toAdd, alreadyThere, notSent);
    }

    public void saveResult(SyncResultRequest request) {
        delivery.markAsPushed(request.cardId(), request.ankiNoteId());
    }

    private NoteToAdd toNote(Draft draft, String ankiDeck) {
        List<SoundFile> sounds = Stream.of(draft.wordSound(), draft.sentenceSound())
                .filter(Objects::nonNull)
                .map(this::toFile)
                .toList();
        return new NoteToAdd(draft.cardId(), draft.word(), ankiDeck, draft.front(), draft.back(), sounds);
    }

    private SoundFile toFile(Sound sound) {
        return new SoundFile(sound.file(), links.toUrl(sound.clip()));
    }
}
