package com.ankivocab.service;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Batch;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.LanguageLevel;
import com.ankivocab.entity.User;
import org.springframework.test.util.ReflectionTestUtils;

/** Cards for tests without a database. */
final class TestCards {

    static final CardText TEXT = new CardText("house", "Das Haus ist groß.", "noun", "das Haus, die Häuser");

    private TestCards() {
    }

    static CardResponse response() {
        return new CardResponse(1L, 3L, 2L, "Haus", null, null, null, null, null, null, CardStatus.NEW, null, null,
                null, 0, null, 10, false, null, 0, null);
    }

    static User user() {
        User user = new User("anna@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 7L);
        return user;
    }

    /** The word is "Haus" and the number is 1. */
    static Card card(CardStatus status) {
        Deck deck = new Deck(user(), null, "Lektion 7", "de", "en", LanguageLevel.A1);
        ReflectionTestUtils.setField(deck, "id", 3L);
        Card card = new Card(new Batch(deck), "Haus");
        ReflectionTestUtils.setField(card, "id", 1L);
        card.setStatus(status);
        return card;
    }

    static Card finished(CardStatus status) {
        Card card = card(status);
        card.setText(TEXT);
        card.setSpokenWord("das Haus");
        card.setWordAudio(new AudioClip(new byte[] {1}));
        card.setSentenceAudio(new AudioClip(new byte[] {2}));
        return card;
    }
}
