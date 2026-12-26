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
import jakarta.persistence.Version;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "cards")
public class Card {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deck_id", nullable = false, updatable = false)
    private Deck deck;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false, updatable = false)
    private Batch batch;

    @Column(nullable = false, updatable = false, length = 100)
    private String word;

    @Column(name = "normalized_word", nullable = false, updatable = false, length = 100)
    private String normalizedWord;

    @Column(length = 500)
    private String meaning;

    @Column(name = "example_sentence", length = 1000)
    private String exampleSentence;

    @Column(name = "word_type", length = 30)
    private String wordType;

    @Column(length = 1000)
    private String notes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CardStatus status;

    /** Optimistic locking: Hibernate refuses to save a card that somebody else changed meanwhile. */
    @Version
    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Card() {
        // required by JPA
    }

    /** The owner and the deck are taken from the batch, so they can never disagree. */
    public Card(Batch batch, String word) {
        this.user = batch.getUser();
        this.deck = batch.getDeck();
        this.batch = batch;
        this.word = word.strip();
        this.normalizedWord = WordNormalizer.normalize(word);
        this.status = CardStatus.NEW;
    }

    public void editContent(String meaning, String exampleSentence, String wordType, String notes) {
        this.meaning = meaning;
        this.exampleSentence = exampleSentence;
        this.wordType = wordType;
        this.notes = notes;
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public Deck getDeck() {
        return deck;
    }

    public Batch getBatch() {
        return batch;
    }

    public String getWord() {
        return word;
    }

    public String getNormalizedWord() {
        return normalizedWord;
    }

    public String getMeaning() {
        return meaning;
    }

    public String getExampleSentence() {
        return exampleSentence;
    }

    public String getWordType() {
        return wordType;
    }

    public String getNotes() {
        return notes;
    }

    public CardStatus getStatus() {
        return status;
    }

    public void setStatus(CardStatus status) {
        this.status = status;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
