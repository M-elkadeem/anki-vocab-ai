package com.ankivocab.service;

import com.ankivocab.client.AiServiceClient;
import com.ankivocab.client.AiServiceClient.GeneratedCard;
import com.ankivocab.client.AiServiceClient.Languages;
import com.ankivocab.client.AiServiceException;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.Deck;
import com.ankivocab.repository.AudioClipRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.service.CardAudio.Sound;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills one waiting card. The calls to the AI take seconds, so they happen between short transactions and
 * never inside one. Otherwise every waiting call would block a database connection.
 */
@Service
public class GenerationService {

    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);

    private static final int CARDS_PER_RETRY = 100;

    /** What a worker needs to know about its card. The missing parts are null. */
    private record Job(Long cardId, String word, Languages languages, boolean hasText,
                       String spokenWord, String sentence, boolean hasWordAudio, boolean hasSentenceAudio) {
    }

    private final CardRepository cards;
    private final AudioClipRepository clips;
    private final CardWorkflow workflow;
    private final AiServiceClient ai;
    private final CardAudio audio;
    private final Circuits circuits;
    private final RetryPlan retries;
    private final TransactionTemplate transaction;

    public GenerationService(CardRepository cards, AudioClipRepository clips, CardWorkflow workflow,
                             AiServiceClient ai, CardAudio audio, Circuits circuits, RetryPlan retries,
                             PlatformTransactionManager transactions) {
        this.cards = cards;
        this.clips = clips;
        this.workflow = workflow;
        this.ai = ai;
        this.audio = audio;
        this.circuits = circuits;
        this.retries = retries;
        this.transaction = new TransactionTemplate(transactions);
    }

    /** Puts cards back in the queue that were unfinished when the backend stopped. */
    public int recoverUnfinishedCards() {
        Integer recovered = transaction.execute(status -> {
            List<Card> unfinished = cards.findByStatusInOrderById(
                    List.of(CardStatus.GENERATING, CardStatus.GENERATED));
            unfinished.forEach(card -> workflow.move(card, CardStatus.NEW));
            return unfinished.size();
        });
        return recovered == null ? 0 : recovered;
    }

    /** Puts failed cards back in the queue when their pause is over. */
    public int retryDueCards() {
        if (!circuits.aiAcceptsCalls()) {
            return 0;
        }
        Integer retried = transaction.execute(status -> {
            List<Card> due = cards.lockCardsToRetry(CARDS_PER_RETRY);
            due.forEach(card -> workflow.move(card, CardStatus.NEW));
            return due.size();
        });
        return retried == null ? 0 : retried;
    }

    public boolean hasWaitingCards() {
        return cards.existsByStatus(CardStatus.NEW);
    }

    /** Works on the next waiting card. Returns false if there is none. */
    public boolean processNext() {
        Optional<Job> next = transaction.execute(status -> claimNext());
        if (next == null || next.isEmpty()) {
            return false;
        }
        Job job = next.get();
        try {
            generate(job);
        } catch (AiServiceException e) {
            log.warn("Card {} failed: {}", job.cardId(), e.getMessage());
            fail(job, e.getMessage(), e.isRetryable(), e.isPaused());
        } catch (RuntimeException e) {
            log.error("Card {} failed", job.cardId(), e);
            fail(job, "Something went wrong. The log of the backend has the details", true, false);
        }
        return true;
    }

    private Optional<Job> claimNext() {
        return cards.lockNextWaitingCard().flatMap(cards::findById).map(card -> {
            workflow.move(card, CardStatus.GENERATING);
            card.setFailureReason(null);
            Deck deck = card.getDeck();
            return new Job(card.getId(), card.getWord(),
                    new Languages(deck.getLearningLanguage(), deck.getMeaningLanguage(), deck.getLevel()),
                    card.getText().isComplete(), card.getSpokenWord(), card.getExampleSentence(),
                    card.getWordAudio() != null, card.getSentenceAudio() != null);
        });
    }

    private void generate(Job job) {
        String spokenWord = job.spokenWord();
        String sentence = job.sentence();
        // A card that already has its text only needs the audio. This saves AI credit after a restart.
        if (job.hasText()) {
            change(job, card -> workflow.move(card, CardStatus.GENERATED));
        } else {
            GeneratedCard generated = ai.generate(job.word(), job.languages());
            if (!generated.knownWord()) {
                change(job, card -> {
                    card.setFailedAttempts(0);
                    card.setProblem(CardProblem.UNKNOWN_WORD);
                    card.setSuggestion(generated.suggestion());
                    workflow.move(card, CardStatus.PENDING_REVIEW);
                });
                return;
            }
            spokenWord = generated.spokenWord();
            sentence = generated.exampleSentence();
            change(job, card -> {
                card.setFailedAttempts(0);
                card.setText(generated.text());
                card.setSpokenWord(generated.spokenWord());
                workflow.move(card, CardStatus.GENERATED);
            });
        }

        String language = job.languages().learning();
        Sound word = job.hasWordAudio() ? Sound.NONE
                : audio.speak(spokenWord == null ? job.word() : spokenWord, language);
        Sound example = job.hasText() && job.hasSentenceAudio() ? Sound.NONE : audio.speak(sentence, language);
        change(job, card -> {
            if (word.mp3() != null) {
                card.setWordAudio(clips.save(new AudioClip(word.mp3())));
            }
            if (example.mp3() != null) {
                card.setSentenceAudio(clips.save(new AudioClip(example.mp3())));
            }
            card.setProblem(word.failed() || example.failed() ? CardProblem.NO_AUDIO : null);
            workflow.move(card, CardStatus.PENDING_REVIEW);
        });
    }

    private void fail(Job job, String reason, boolean retryable, boolean notTried) {
        change(job, card -> {
            card.setFailureReason(reason.length() <= 500 ? reason : reason.substring(0, 500));
            workflow.move(card, CardStatus.FAILED);
            if (notTried) {
                // The card did nothing wrong, so this does not count as a failure.
                card.setNextRetryAt(Instant.now().plus(retries.pauseWhileAiIsPaused()));
                return;
            }
            card.setFailedAttempts(card.getFailedAttempts() + 1);
            if (retryable) {
                retries.pauseAfter(card.getFailedAttempts())
                        .ifPresent(pause -> card.setNextRetryAt(Instant.now().plus(pause)));
            }
        });
    }

    private void change(Job job, Consumer<Card> change) {
        transaction.executeWithoutResult(status -> change.accept(cards.findById(job.cardId()).orElseThrow()));
    }
}
