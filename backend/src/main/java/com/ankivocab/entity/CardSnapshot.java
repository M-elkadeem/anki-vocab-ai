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

/** The content of a card before a change, so that the change can be undone. */
@Entity
@Table(name = "card_snapshots")
public class CardSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id", nullable = false, updatable = false)
    private Card card;

    @Column(updatable = false, length = 500)
    private String meaning;

    @Column(name = "example_sentence", updatable = false, length = 1000)
    private String exampleSentence;

    @Column(name = "word_type", updatable = false, length = 30)
    private String wordType;

    @Column(updatable = false, length = 1000)
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sentence_audio_id", updatable = false)
    private AudioClip sentenceAudio;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    private CardProblem problem;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CardSnapshot() {
        // required by JPA
    }

    public CardSnapshot(Card card) {
        this.card = card;
        this.meaning = card.getMeaning();
        this.exampleSentence = card.getExampleSentence();
        this.wordType = card.getWordType();
        this.notes = card.getNotes();
        this.sentenceAudio = card.getSentenceAudio();
        this.problem = card.getProblem();
    }

    public CardText getText() {
        return new CardText(meaning, exampleSentence, wordType, notes);
    }

    public AudioClip getSentenceAudio() {
        return sentenceAudio;
    }

    public CardProblem getProblem() {
        return problem;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
