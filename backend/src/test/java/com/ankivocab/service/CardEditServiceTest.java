package com.ankivocab.service;

import static com.ankivocab.entity.CardStatus.APPROVED;
import static com.ankivocab.entity.CardStatus.FAILED;
import static com.ankivocab.entity.CardStatus.PENDING_REVIEW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.ankivocab.client.AiServiceClient;
import com.ankivocab.client.AiServiceClient.Languages;
import com.ankivocab.client.AiServiceClient.RevisedCard;
import com.ankivocab.client.AiServiceException;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.UpdateCardRequest;
import com.ankivocab.entity.AudioClip;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardSnapshot;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.LanguageLevel;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.UnusableRequestException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.AudioClipRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardSnapshotRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** Changes by hand and with the AI, without a database. */
class CardEditServiceTest {

    private static final Languages GERMAN = new Languages("de", "en", LanguageLevel.A1);
    private static final CardText OLD = TestCards.TEXT;

    private final CardRepository cards = mock();
    private final CardSnapshotRepository snapshots = mock();
    private final AiServiceClient ai = mock();
    private final ApiMapper mapper = mock();
    private final CardResponse response = TestCards.response();
    private CardEditService service;

    @BeforeEach
    void newService() {
        AudioClipRepository clips = mock();
        when(clips.save(any())).thenAnswer(call -> call.getArgument(0));
        when(cards.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        when(cards.reserveAiChange(1L, 10)).thenReturn(1);
        when(mapper.toResponse(any(Card.class))).thenReturn(response);
        when(ai.speak(any(), any())).thenReturn(new byte[] {9});
        service = new CardEditService(cards, snapshots, clips, new OwnCards(cards, TestCards::user),
                new CardWorkflow(mock(), event -> { }), ai, new CardAudio(ai), mapper,
                mock(PlatformTransactionManager.class));
    }

    // ---------- by hand ----------

    @Test
    void missingFieldsStayAndBlankOnesAreCleared() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        assertThat(edit(" home ", null, " ", null)).isSameAs(response);

        assertThat(card.getText()).isEqualTo(new CardText("home", OLD.exampleSentence(), null, OLD.notes()));
        // The sentence is the same, so its audio stays and costs no call.
        verifyNoInteractions(ai);
        assertThat(card.getSentenceAudio().getMp3()).containsExactly(2);
        verify(snapshots).save(any(CardSnapshot.class));
    }

    @Test
    void newSentenceGetsNewAudio() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        edit(null, "Mein Haus ist klein.", null, null);
        verify(ai).speak("Mein Haus ist klein.", "de");
        verifyNoMoreInteractions(ai);
        assertThat(card.getSentenceAudio().getMp3()).containsExactly(9);
        assertThat(card.getWordAudio().getMp3()).containsExactly(1);
    }

    @Test
    void oldAudioIsNotKeptForANewSentence() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        when(ai.speak(any(), any())).thenThrow(new AiServiceException("audio_unavailable", "x", true, null));
        edit(null, "Neu.", null, null);
        assertThat(card.getSentenceAudio()).isNull();
        assertThat(card.getProblem()).isEqualTo(CardProblem.NO_AUDIO);

        // Saving again tries the audio again, and the problem goes away.
        org.mockito.Mockito.reset(ai);
        when(ai.speak(any(), any())).thenReturn(new byte[] {8});
        edit(null, null, null, null);
        assertThat(card.getSentenceAudio().getMp3()).containsExactly(8);
        assertThat(card.getProblem()).isNull();
    }

    @Test
    void savingWithoutAChangeCannotBeUndone() {
        stored(TestCards.finished(PENDING_REVIEW));
        edit(null, null, null, null);
        verifyNoInteractions(snapshots);
    }

    @Test
    void failedCardIsReadyOnceItIsWrittenByHand() {
        Card card = stored(TestCards.card(FAILED));
        card.setFailureReason("No answer");
        card.setFailedAttempts(3);
        edit("house", null, null, null);
        assertThat(card.getStatus()).isEqualTo(FAILED);
        assertThat(card.getFailedAttempts()).isEqualTo(3);
        verifyNoInteractions(ai);

        edit(null, "Das Haus.", null, null);
        assertThat(card.getStatus()).isEqualTo(PENDING_REVIEW);
        assertThat(card.getFailureReason()).isNull();
        assertThat(card.getFailedAttempts()).isZero();
        verify(ai).speak("Haus", "de");
        verify(ai).speak("Das Haus.", "de");
        assertThat(card.getWordAudio()).isNotNull();
    }

    @Test
    void unknownWordStaysAProblemUntilTheCardIsComplete() {
        Card card = stored(TestCards.card(PENDING_REVIEW));
        card.setProblem(CardProblem.UNKNOWN_WORD);
        edit("house", null, null, null);
        assertThat(card.getProblem()).isEqualTo(CardProblem.UNKNOWN_WORD);
        edit(null, "Das Haus.", null, null);
        assertThat(card.getProblem()).isNull();
    }

    @Test
    void oldCopyIsRefusedBeforeAndDuringTheWork() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        assertThatThrownBy(() -> service.update(1L, new UpdateCardRequest(4L, "x", null, null, null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("changed in the meantime");

        when(ai.speak(any(), any())).thenAnswer(call -> {
            ReflectionTestUtils.setField(card, "version", 1L);
            return new byte[] {9};
        });
        assertThatThrownBy(() -> edit(null, "Neu.", null, null)).hasMessageContaining("changed in the meantime");
        assertThat(card.getText()).isEqualTo(OLD);
    }

    @Test
    void decidedCardCannotBeChanged() {
        stored(TestCards.finished(APPROVED));
        for (Runnable change : new Runnable[] {() -> edit("x", null, null, null), () -> service.askAi(1L, "x"),
                () -> service.undo(1L)}) {
            assertThatThrownBy(change::run).isInstanceOf(ConflictException.class)
                    .hasMessage("A card with status APPROVED cannot be changed");
        }
    }

    // ---------- with the AI ----------

    @Test
    void aiGetsTheCardAndTheRequest() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        when(ai.revise("Haus", OLD, GERMAN, "shorter"))
                .thenReturn(new RevisedCard(true, "home", OLD.exampleSentence(), "noun", null));
        assertThat(service.askAi(1L, " shorter ")).isSameAs(response);
        assertThat(card.getMeaning()).isEqualTo("home");

        when(ai.revise(any(), any(), any(), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(new RevisedCard(true, "flat", OLD.exampleSentence(), "noun", null));
        assertThat(service.writeNewVersion(1L)).isSameAs(response);
        assertThat(card.getMeaning()).isEqualTo("flat");
        verify(cards, never()).returnAiChange(any());
    }

    @Test
    void limitIsCheckedBeforeTheAiIsPaid() {
        stored(TestCards.finished(PENDING_REVIEW));
        when(cards.reserveAiChange(any(), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> service.askAi(1L, "x")).isInstanceOf(ConflictException.class)
                .hasMessageContaining("10 times");
        verifyNoInteractions(ai);
    }

    @Test
    void changeIsGivenBackIfTheAiDoesNotAnswer() {
        stored(TestCards.finished(PENDING_REVIEW));
        AiServiceException down = new AiServiceException("unreachable", "x", true, null);
        when(ai.revise(any(), any(), any(), any())).thenThrow(down);
        assertThatThrownBy(() -> service.askAi(1L, "x")).isSameAs(down);
        verify(cards).returnAiChange(1L);
    }

    @Test
    void otherQuestionsChangeNothing() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        when(ai.revise(any(), any(), any(), any())).thenReturn(new RevisedCard(false, null, null, null, null));
        assertThatThrownBy(() -> service.askAi(1L, "What time is it?")).isInstanceOf(UnusableRequestException.class);
        assertThat(card.getText()).isEqualTo(OLD);
    }

    @Test
    void aiOnlyChangesFinishedCards() {
        Card card = stored(TestCards.card(PENDING_REVIEW));
        assertThatThrownBy(() -> service.askAi(1L, "x"))
                .hasMessage("The AI can only change a finished card. Use retry for this one");
        card.setProblem(CardProblem.UNKNOWN_WORD);
        assertThatThrownBy(() -> service.askAi(1L, "x"))
                .hasMessage("Accept the suggestion or reject the card first");
        stored(TestCards.finished(FAILED));
        assertThatThrownBy(() -> service.askAi(1L, "x")).isInstanceOf(ConflictException.class);
        verifyNoInteractions(ai);
    }

    // ---------- undo ----------

    @Test
    void undoRestoresTextAudioAndProblem() {
        Card before = TestCards.finished(PENDING_REVIEW);
        before.setProblem(CardProblem.NO_AUDIO);
        CardSnapshot snapshot = new CardSnapshot(before);
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        card.setText(new CardText("x", "y", null, null));
        card.setSentenceAudio(new AudioClip(new byte[] {9}));
        when(snapshots.findFirstByCardIdOrderByIdDesc(1L)).thenReturn(Optional.of(snapshot));

        assertThat(service.undo(1L)).isSameAs(response);

        assertThat(card.getText()).isEqualTo(OLD);
        assertThat(card.getSentenceAudio()).isSameAs(before.getSentenceAudio());
        assertThat(card.getProblem()).isEqualTo(CardProblem.NO_AUDIO);
        verify(snapshots).delete(snapshot);
    }

    @Test
    void nothingToUndo() {
        stored(TestCards.finished(PENDING_REVIEW));
        assertThatThrownBy(() -> service.undo(1L)).hasMessage("There is nothing to undo");
    }

    private Card stored(Card card) {
        when(cards.findByIdAndUserId(1L, 7L)).thenReturn(Optional.of(card));
        return card;
    }

    private CardResponse edit(String meaning, String sentence, String type, String notes) {
        return service.update(1L, new UpdateCardRequest(0L, meaning, sentence, type, notes));
    }
}
