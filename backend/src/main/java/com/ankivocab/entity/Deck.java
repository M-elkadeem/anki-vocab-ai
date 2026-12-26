package com.ankivocab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "decks")
public class Deck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    /** Optional: null means that the deck is not in a collection. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "collection_id")
    private DeckCollection collection;

    @Column(nullable = false, length = 100)
    private String name;

    /** Language code of the words, such as "de". */
    @Column(name = "learning_language", nullable = false, length = 12)
    private String learningLanguage;

    /** Language code of the meanings, such as "en". */
    @Column(name = "meaning_language", nullable = false, length = 12)
    private String meaningLanguage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 2)
    private LanguageLevel level;

    /** The deck in Anki that receives the approved cards. Null until the user chooses one. */
    @Column(name = "anki_deck", length = 500)
    private String ankiDeck;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Deck() {
        // required by JPA
    }

    public Deck(User user, DeckCollection collection, String name,
                String learningLanguage, String meaningLanguage, LanguageLevel level) {
        this.user = user;
        this.collection = collection;
        this.name = name.strip();
        this.learningLanguage = learningLanguage;
        this.meaningLanguage = meaningLanguage;
        this.level = level;
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public DeckCollection getCollection() {
        return collection;
    }

    public String getName() {
        return name;
    }

    public String getLearningLanguage() {
        return learningLanguage;
    }

    public String getMeaningLanguage() {
        return meaningLanguage;
    }

    public LanguageLevel getLevel() {
        return level;
    }

    public String getAnkiDeck() {
        return ankiDeck;
    }

    public void setAnkiDeck(String ankiDeck) {
        this.ankiDeck = ankiDeck;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
