package com.ankivocab.service;

import static com.ankivocab.entity.CardStatus.FAILED;
import static com.ankivocab.entity.CardStatus.GENERATED;
import static com.ankivocab.entity.CardStatus.GENERATING;
import static com.ankivocab.entity.CardStatus.NEW;
import static com.ankivocab.entity.CardStatus.PENDING_REVIEW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.ankivocab.client.AiServiceClient;
import com.ankivocab.client.AiServiceClient.GeneratedCard;
import com.ankivocab.client.AiServiceClient.Languages;
import com.ankivocab.client.AiServiceException;
import com.ankivocab.client.Circuits;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.entity.LanguageLevel;
import com.ankivocab.repository.AudioClipRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardStatusHistoryRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** What one worker does with one card. */
class GenerationServiceTest {

    private static final Languages GERMAN = new Languages("de", "en", LanguageLevel.A1);
    private static final GeneratedCard HAUS = new GeneratedCard(true, null, "house", "Das Haus ist groß.", "noun",
            "das Haus, die Häuser", "das Haus");

    private final CardRepository cards = mock();
    private final AiServiceClient ai = mock();
    private final Circuits circuits = mock();
    private final List<CardStatus> moves = new ArrayList<>();
    private GenerationService service;

    @BeforeEach
    void newService() {
        CardStatusHistoryRepository history = mock();
        when(history.save(any())).thenAnswer(call -> {
            moves.add(call.<CardStatusHistory>getArgument(0).getNewStatus());
            return null;
        });
        AudioClipRepository clips = mock();
        when(clips.save(any())).thenAnswer(call -> call.getArgument(0));
        RetryPlan plan = new RetryPlan(new RetryProperties(Duration.ofSeconds(100), 10, Duration.ofHours(10), 3,
                Duration.ofSeconds(5)));
        service = new GenerationService(cards, clips, new CardWorkflow(history, event -> { }), ai, new CardAudio(ai),
                circuits, plan, mock(PlatformTransactionManager.class));
    }

    @Test
    void fillsANewCard() {
        Card card = waiting(TestCards.card(NEW));
        card.setFailureReason("old");
        card.setFailedAttempts(2);
        when(ai.generate("Haus", GERMAN)).thenReturn(HAUS);
        when(ai.speak("das Haus", "de")).thenReturn(new byte[] {1});
        when(ai.speak("Das Haus ist groß.", "de")).thenReturn(new byte[] {2});

        assertThat(service.processNext()).isTrue();

        assertThat(moves).containsExactly(GENERATING, GENERATED, PENDING_REVIEW);
        assertThat(card.getText()).isEqualTo(HAUS.text());
        assertThat(card.getSpokenWord()).isEqualTo("das Haus");
        assertThat(card.getWordAudio().getMp3()).containsExactly(1);
        assertThat(card.getSentenceAudio().getMp3()).containsExactly(2);
        assertThat(card.getProblem()).isNull();
        assertThat(card.getFailureReason()).isNull();
        assertThat(card.getFailedAttempts()).isZero();
    }

    @Test
    void emptyQueueIsNotWork() {
        when(cards.lockNextWaitingCard()).thenReturn(Optional.empty());
        assertThat(service.processNext()).isFalse();
        verifyNoInteractions(ai);
    }

    @Test
    void wordIsReadOutIfTheAiGivesNoSpokenForm() {
        waiting(TestCards.card(NEW));
        when(ai.generate(any(), any())).thenReturn(new GeneratedCard(true, null, "house", "Satz", null, null, null));
        service.processNext();
        verify(ai).speak("Haus", "de");
    }

    @Test
    void misspelledWordGoesToTheUserWithTheSuggestion() {
        Card card = waiting(TestCards.card(NEW));
        card.setFailedAttempts(2);
        when(ai.generate(any(), any())).thenReturn(new GeneratedCard(false, "Maus", null, null, null, null, null));

        service.processNext();

        assertThat(card.getStatus()).isEqualTo(PENDING_REVIEW);
        assertThat(card.getProblem()).isEqualTo(CardProblem.UNKNOWN_WORD);
        assertThat(card.getSuggestion()).isEqualTo("Maus");
        assertThat(card.getFailedAttempts()).isZero();
        verify(ai, never()).speak(any(), any());
    }

    @Test
    void onlyMissingAudioIsMade() {
        Card card = waiting(TestCards.finished(NEW));
        AudioClip word = card.getWordAudio();
        card.setSentenceAudio(null);
        card.setProblem(CardProblem.NO_AUDIO);
        when(ai.speak(anyString(), anyString())).thenReturn(new byte[] {9});

        service.processNext();

        verify(ai).speak(TestCards.TEXT.exampleSentence(), "de");
        verifyNoMoreInteractions(ai);
        assertThat(card.getWordAudio()).isSameAs(word);
        assertThat(card.getSentenceAudio().getMp3()).containsExactly(9);
        assertThat(card.getProblem()).isNull();
        assertThat(moves).containsExactly(GENERATING, GENERATED, PENDING_REVIEW);

        // The other way round.
        card.setStatus(NEW);
        card.setWordAudio(null);
        AudioClip sentence = card.getSentenceAudio();
        service.processNext();
        verify(ai).speak("das Haus", "de");
        assertThat(card.getSentenceAudio()).isSameAs(sentence);
    }

    @Test
    void cardWithoutSoundIsStillUseful() {
        for (String broken : List.of("das Haus", "Das Haus ist groß.")) {
            reset(ai);
            Card card = waiting(TestCards.card(NEW));
            when(ai.generate(any(), any())).thenReturn(HAUS);
            when(ai.speak(any(), any())).thenAnswer(call -> {
                if (call.getArgument(0).equals(broken)) {
                    throw new AiServiceException("audio_unavailable", "x", true, null);
                }
                return new byte[] {1};
            });
            service.processNext();
            assertThat(card.getStatus()).isEqualTo(PENDING_REVIEW);
            assertThat(card.getProblem()).isEqualTo(CardProblem.NO_AUDIO);
        }
    }

    // ---------- failures ----------

    @Test
    void pausesGrowUntilTheCardIsGivenUp() {
        Card card = waiting(TestCards.card(NEW));
        when(ai.generate(any(), any())).thenThrow(new AiServiceException("unreachable", "No answer", true, null));

        service.processNext();
        assertThat(card.getStatus()).isEqualTo(FAILED);
        assertThat(card.getFailureReason()).isEqualTo("No answer");
        assertThat(card.getFailedAttempts()).isEqualTo(1);
        retryIn(card, 100);

        card.setStatus(NEW);
        service.processNext();
        assertThat(card.getFailedAttempts()).isEqualTo(2);
        retryIn(card, 1000);

        card.setStatus(NEW);
        service.processNext();
        assertThat(card.getFailedAttempts()).isEqualTo(3);
        assertThat(card.getNextRetryAt()).isNull();
    }

    @Test
    void cardThatWasNotTriedIsNotBlamed() {
        Card card = waiting(TestCards.card(NEW));
        when(ai.generate(any(), any())).thenThrow(new AiServiceException("paused", "Pause", true, null));
        service.processNext();
        assertThat(card.getStatus()).isEqualTo(FAILED);
        assertThat(card.getFailedAttempts()).isZero();
        retryIn(card, 100);
    }

    @Test
    void refusedWordWaitsForTheUser() {
        Card card = waiting(TestCards.card(NEW));
        when(ai.generate(any(), any())).thenThrow(new AiServiceException("ai_refused", "Refused", false, null));
        service.processNext();
        assertThat(card.getFailedAttempts()).isEqualTo(1);
        assertThat(card.getNextRetryAt()).isNull();
    }

    @Test
    void surprisesDoNotStopTheWorkerAndShowNoDetails() {
        Card card = waiting(TestCards.card(NEW));
        when(ai.generate(any(), any())).thenThrow(new IllegalStateException("secret detail"));
        assertThat(service.processNext()).isTrue();
        assertThat(card.getStatus()).isEqualTo(FAILED);
        assertThat(card.getFailureReason()).startsWith("Something went wrong").doesNotContain("secret");
        retryIn(card, 100);
    }

    @Test
    void longReasonIsCutToTheSizeOfTheColumn() {
        for (int length : new int[] {499, 500, 501}) {
            reset(ai);
            Card card = waiting(TestCards.card(NEW));
            when(ai.generate(any(), any())).thenThrow(new AiServiceException("x", "x".repeat(length), true, null));
            service.processNext();
            assertThat(card.getFailureReason()).hasSize(Math.min(length, 500));
        }
    }

    // ---------- the queue ----------

    @Test
    void dueCardsGoBackInTheQueueUnlessTheAiIsPaused() {
        Card one = TestCards.card(FAILED);
        Card two = TestCards.card(FAILED);
        when(cards.lockCardsToRetry(anyInt())).thenReturn(List.of(one, two));

        assertThat(service.retryDueCards()).isZero();
        assertThat(one.getStatus()).isEqualTo(FAILED);

        when(circuits.aiAcceptsCalls()).thenReturn(true);
        assertThat(service.retryDueCards()).isEqualTo(2);
        assertThat(one.getStatus()).isEqualTo(NEW);
        assertThat(two.getStatus()).isEqualTo(NEW);
    }

    @Test
    void unfinishedCardsAreContinuedAfterARestart() {
        Card one = TestCards.card(GENERATING);
        Card two = TestCards.finished(GENERATED);
        when(cards.findByStatusInOrderById(List.of(GENERATING, GENERATED))).thenReturn(List.of(one, two));
        assertThat(service.recoverUnfinishedCards()).isEqualTo(2);
        assertThat(one.getStatus()).isEqualTo(NEW);
        assertThat(two.getStatus()).isEqualTo(NEW);
    }

    @Test
    void knowsWhetherCardsAreWaiting() {
        assertThat(service.hasWaitingCards()).isFalse();
        when(cards.existsByStatus(NEW)).thenReturn(true);
        assertThat(service.hasWaitingCards()).isTrue();
    }

    private Card waiting(Card card) {
        when(cards.lockNextWaitingCard()).thenReturn(Optional.of(1L));
        when(cards.findById(1L)).thenReturn(Optional.of(card));
        return card;
    }

    /** With 20 % tolerance for the random part. */
    private static void retryIn(Card card, long seconds) {
        long expected = seconds + seconds / 10;
        assertThat(card.getNextRetryAt())
                .isCloseTo(Instant.now().plusSeconds(expected), within(seconds / 10 + 2, ChronoUnit.SECONDS));
    }
}
