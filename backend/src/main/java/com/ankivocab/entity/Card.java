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

    /** Only changes when the user accepts the suggestion for a misspelled word. */
    @Column(nullable = false, length = 100)
    private String word;

    @Column(name = "normalized_word", nullable = false, length = 100)
    private String normalizedWord;

    @Column(length = 500)
    private String meaning;

    @Column(name = "example_sentence", length = 1000)
    private String exampleSentence;

    @Column(name = "word_type", length = 30)
    private String wordType;

    @Column(length = 1000)
    private String notes;

    /** What the voice says for the word, for example "das Haus". */
    @Column(name = "spoken_word", length = 150)
    private String spokenWord;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "word_audio_id")
    private AudioClip wordAudio;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sentence_audio_id")
    private AudioClip sentenceAudio;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private CardProblem problem;

    @Column(length = 100)
    private String suggestion;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    /** Failures in a row. */
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    /** Null if the card is not tried again automatically. */
    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    /** The number of the note in Anki. Null if the card is not there. */
    @Column(name = "anki_note_id")
    private Long ankiNoteId;

    /** Read-only here: CardRepository counts in the database, so parallel requests cannot pass the limit. */
    @Column(name = "ai_changes", nullable = false, insertable = false, updatable = false)
    private int aiChanges;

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

    /** A card that already exists in Anki. */
    public static Card fromAnki(Batch batch, String word, CardText text, long ankiNoteId) {
        Card card = new Card(batch, word);
        card.setText(text);
        card.ankiNoteId = ankiNoteId;
        card.status = CardStatus.PUSHED;
        return card;
    }

    /** Replaces a misspelled word. Everything that belonged to the old word is cleared. */
    public void correctWord(String correctWord) {
        this.word = correctWord.strip();
        this.normalizedWord = WordNormalizer.normalize(correctWord);
        this.spokenWord = null;
        this.wordAudio = null;
        this.sentenceAudio = null;
        this.problem = null;
        this.suggestion = null;
        editContent(null, null, null, null);
    }

    public CardText getText() {
        return new CardText(meaning, exampleSentence, wordType, notes);
    }

    public void setText(CardText text) {
        editContent(text.meaning(), text.exampleSentence(), text.wordType(), text.notes());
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

    public String getSpokenWord() {
        return spokenWord;
    }

    public void setSpokenWord(String spokenWord) {
        this.spokenWord = spokenWord;
    }

    public AudioClip getWordAudio() {
        return wordAudio;
    }

    public void setWordAudio(AudioClip wordAudio) {
        this.wordAudio = wordAudio;
    }

    public AudioClip getSentenceAudio() {
        return sentenceAudio;
    }

    public void setSentenceAudio(AudioClip sentenceAudio) {
        this.sentenceAudio = sentenceAudio;
    }

    public CardProblem getProblem() {
        return problem;
    }

    public void setProblem(CardProblem problem) {
        this.problem = problem;
    }

    /** The suggested spelling, as long as the misspelling is still a problem. */
    public String getSuggestion() {
        return problem == CardProblem.UNKNOWN_WORD ? suggestion : null;
    }

    public void setSuggestion(String suggestion) {
        this.suggestion = suggestion;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public int getFailedAttempts() {
        return failedAttempts;
    }

    public void setFailedAttempts(int failedAttempts) {
        this.failedAttempts = failedAttempts;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public void setNextRetryAt(Instant nextRetryAt) {
        this.nextRetryAt = nextRetryAt;
    }

    public Long getAnkiNoteId() {
        return ankiNoteId;
    }

    public void setAnkiNoteId(Long ankiNoteId) {
        this.ankiNoteId = ankiNoteId;
    }

    public int getAiChanges() {
        return aiChanges;
    }

    public CardStatus getStatus() {
        return status;
    }

    /** Application code uses CardWorkflow instead, which checks the move and writes the history. */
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
