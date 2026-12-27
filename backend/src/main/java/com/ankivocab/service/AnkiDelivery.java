package com.ankivocab.service;

import com.ankivocab.client.AnkiNote;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.repository.CardRepository;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What sending from this computer and the sync script have in common. */
@Component
class AnkiDelivery {

    /** A copy of the card in the format of Anki, so that no transaction is open while Anki works. */
    record Draft(Long cardId, Long userId, String word, String front, String back, Sound wordSound,
                 Sound sentenceSound) {
    }

    record Sound(String file, AudioClip clip) {
    }

    private final CardRepository cards;
    private final OwnCards ownCards;
    private final CardWorkflow workflow;

    AnkiDelivery(CardRepository cards, OwnCards ownCards, CardWorkflow workflow) {
        this.cards = cards;
        this.ownCards = ownCards;
        this.workflow = workflow;
    }

    /** Empty if a parallel request has already sent the card. */
    @Transactional(readOnly = true)
    public Optional<Draft> draft(Long cardId) {
        Card card = ownCards.find(cardId);
        if (card.getStatus() == CardStatus.PUSHED) {
            return Optional.empty();
        }
        if (card.getStatus() != CardStatus.APPROVED) {
            throw new ConflictException("The card is not approved any more");
        }
        Sound word = sound(card.getWordAudio());
        Sound sentence = sound(card.getSentenceAudio());
        return Optional.of(new Draft(card.getId(), card.getUser().getId(), card.getWord(),
                AnkiFormat.front(card.getWord(), word == null ? null : word.file()),
                AnkiFormat.back(card.getText(), sentence == null ? null : sentence.file()), word, sentence));
    }

    /** True if this note was made from this card, so that only the answer of Anki got lost. */
    public boolean isSameCard(Draft draft, AnkiNote note) {
        return note.fields().size() == 2
                && AnkiFormat.plain(note.front()).equals(AnkiFormat.plain(draft.front()))
                && AnkiFormat.plain(note.fields().get(1)).equals(AnkiFormat.plain(draft.back()))
                && !cards.existsByUserIdAndAnkiNoteIdAndIdNot(draft.userId(), note.id(), draft.cardId());
    }

    /** Doing this twice changes nothing. */
    @Transactional
    public void markAsPushed(Long cardId, long noteId) {
        Card card = ownCards.lock(cardId);
        if (card.getStatus() != CardStatus.PUSHED) {
            workflow.move(card, CardStatus.PUSHED);
            card.setAnkiNoteId(noteId);
        }
    }

    static String alreadyThere(AnkiNote note, String ankiDeck) {
        return "Anki already has \"" + AnkiFormat.plain(note.front()) + "\""
                + (ankiDeck == null ? "" : " in the deck \"" + ankiDeck + "\"");
    }

    /** The name comes from the content, so a file can never replace a different one in Anki. */
    private static Sound sound(AudioClip clip) {
        if (clip == null) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(clip.getMp3());
            return new Sound("anki_vocab_ai_" + HexFormat.of().formatHex(hash, 0, 16) + ".mp3", clip);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
