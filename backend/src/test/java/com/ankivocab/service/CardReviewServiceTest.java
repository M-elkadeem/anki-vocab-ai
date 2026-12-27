package com.ankivocab.service;

import static com.ankivocab.entity.CardStatus.APPROVED;
import static com.ankivocab.entity.CardStatus.FAILED;
import static com.ankivocab.entity.CardStatus.GENERATING;
import static com.ankivocab.entity.CardStatus.NEW;
import static com.ankivocab.entity.CardStatus.PENDING_REVIEW;
import static com.ankivocab.entity.CardStatus.PUSHED;
import static com.ankivocab.entity.CardStatus.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ankivocab.dto.ApproveAllResponse.LeftOut;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.entity.Batch;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.Deck;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.repository.BatchRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardSnapshotRepository;
import com.ankivocab.repository.DeckRepository;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The rules of the review, without a database. Mockito plays the parts around the service. */
class CardReviewServiceTest {

    private final CardRepository cards = mock();
    private final BatchRepository batches = mock();
    private final DeckRepository decks = mock();
    private final CardSnapshotRepository snapshots = mock();
    private final CardResponses responses = mock();
    private final CardResponse response = TestCards.response();
    private CardReviewService service;

    @BeforeEach
    void newService() {
        CurrentUser user = TestCards::user;
        service = new CardReviewService(cards, batches, decks, snapshots, new OwnCards(cards, user), user,
                new CardWorkflow(mock(), event -> { }), responses);
        when(cards.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        when(responses.of(any(Card.class))).thenReturn(response);
        when(batches.findByIdAndUserId(2L, 7L)).thenReturn(Optional.of(mock(Batch.class)));
    }

    // ---------- one card ----------

    @Test
    void approvesAFinishedCard() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        assertThat(service.approve(1L)).isSameAs(response);
        assertThat(card.getStatus()).isEqualTo(APPROVED);
    }

    @Test
    void incompleteCardCannotBeApproved() {
        Card card = stored(TestCards.card(PENDING_REVIEW));
        refused(() -> service.approve(1L), "The card needs a meaning and an example sentence first");
        card.setText(new CardText("house", null, null, null));
        refused(() -> service.approve(1L), "The card needs a meaning and an example sentence first");
        card.setText(new CardText(null, "Das Haus.", null, null));
        refused(() -> service.approve(1L), "The card needs a meaning and an example sentence first");
        card.setProblem(CardProblem.UNKNOWN_WORD);
        refused(() -> service.approve(1L), "Accept the suggestion, write the card yourself or reject it");
        assertThat(card.getStatus()).isEqualTo(PENDING_REVIEW);
    }

    @Test
    void approvingInTheWrongMomentNamesTheStatus() {
        stored(TestCards.card(GENERATING));
        refused(() -> service.approve(1L), "A card with status GENERATING cannot become APPROVED");
    }

    @Test
    void rejectsAndReopens() {
        Card card = stored(TestCards.finished(PENDING_REVIEW));
        assertThat(service.reject(1L)).isSameAs(response);
        assertThat(card.getStatus()).isEqualTo(REJECTED);
        assertThat(service.reopen(1L)).isSameAs(response);
        assertThat(card.getStatus()).isEqualTo(PENDING_REVIEW);
    }

    @ParameterizedTest
    @EnumSource(CardStatus.class)
    void onlyFailedCardsAndMissingAudioCanBeRetried(CardStatus status) {
        Card card = stored(TestCards.finished(status));
        card.setFailedAttempts(6);
        if (status != FAILED) {
            refused(() -> service.retry(1L), "Nothing is missing on this card. "
                    + "To get another text, ask the AI for a new version");
            assertThat(card.getStatus()).isEqualTo(status);
            assertThat(card.getFailedAttempts()).isEqualTo(6);
        }
        card.setProblem(CardProblem.NO_AUDIO);
        if (status == FAILED || status == PENDING_REVIEW) {
            assertThat(service.retry(1L)).isSameAs(response);
            assertThat(card.getStatus()).isEqualTo(NEW);
            assertThat(card.getFailedAttempts()).isZero();
        } else {
            assertThatThrownBy(() -> service.retry(1L)).isInstanceOf(ConflictException.class);
        }
    }

    /** For example, a failed card that was rejected and then taken back. */
    @Test
    void waitingCardWithoutTextCanBeRetried() {
        Card card = stored(TestCards.card(PENDING_REVIEW));
        assertThat(service.retry(1L)).isSameAs(response);
        assertThat(card.getStatus()).isEqualTo(NEW);

        stored(misspelled("Maus"));
        assertThatThrownBy(() -> service.retry(1L)).isInstanceOf(ConflictException.class);
    }

    @Test
    void acceptedSuggestionReplacesTheWord() {
        Card card = stored(misspelled("Maus"));
        assertThat(service.acceptSuggestion(1L)).isSameAs(response);
        assertThat(card.getWord()).isEqualTo("Maus");
        assertThat(card.getStatus()).isEqualTo(NEW);
        verify(snapshots).deleteByCardId(1L);
    }

    @Test
    void suggestionIsRefusedIfThereIsNoneOrTheDeckHasTheWord() {
        stored(TestCards.finished(PENDING_REVIEW));
        refused(() -> service.acceptSuggestion(1L), "This card has no suggestion");
        stored(misspelled(null));
        refused(() -> service.acceptSuggestion(1L), "This card has no suggestion");
        Card rejected = stored(misspelled("Maus"));
        rejected.setStatus(REJECTED);
        refused(() -> service.acceptSuggestion(1L), "This card has no suggestion");

        stored(misspelled("Maus"));
        when(cards.findExistingWords(3L, Set.of("Maus"))).thenReturn(Set.of("Maus"));
        refused(() -> service.acceptSuggestion(1L),
                "The deck already has a card for \"Maus\". You can reject this one");
        verifyNoInteractions(snapshots);
    }

    // ---------- a whole batch ----------

    @Test
    void approveAllExplainsEveryCardThatIsLeftOut() {
        Card good = TestCards.finished(PENDING_REVIEW);
        Card failed = TestCards.card(FAILED);
        failed.setFailureReason("No answer");
        Card silent = TestCards.finished(PENDING_REVIEW);
        silent.setProblem(CardProblem.NO_AUDIO);
        Card pushed = TestCards.finished(PUSHED);
        batch(good, TestCards.card(GENERATING), failed, silent, misspelled("Maus"), misspelled(null),
                TestCards.card(PENDING_REVIEW), pushed, TestCards.finished(APPROVED), TestCards.card(REJECTED));

        var answer = service.approveAll(2L);

        assertThat(answer.approved()).isEqualTo(1);
        assertThat(good.getStatus()).isEqualTo(APPROVED);
        assertThat(answer.leftOut()).extracting(LeftOut::reason).containsExactly("It is still being made",
                "It failed: No answer", "The audio is missing", "The word is unknown. Did you mean \"Maus\"?",
                "The word is unknown", "The meaning or the sentence is missing");
        assertThat(silent.getStatus()).isEqualTo(PENDING_REVIEW);
        assertThat(pushed.getStatus()).isEqualTo(PUSHED);
    }

    @Test
    void retryAllTakesOnlyCardsWhereSomethingIsMissing() {
        Card failed = TestCards.card(FAILED);
        failed.setFailedAttempts(6);
        Card silent = TestCards.finished(PENDING_REVIEW);
        silent.setProblem(CardProblem.NO_AUDIO);
        Card good = TestCards.finished(PENDING_REVIEW);
        batch(failed, silent, good);

        assertThat(service.retryAll(2L).retried()).isEqualTo(2);
        assertThat(failed.getStatus()).isEqualTo(NEW);
        assertThat(failed.getFailedAttempts()).isZero();
        assertThat(silent.getStatus()).isEqualTo(NEW);
        assertThat(good.getStatus()).isEqualTo(PENDING_REVIEW);
    }

    @Test
    void wholeDeckIsApprovedAndRetried() {
        when(decks.findByIdAndUserId(3L, 7L)).thenReturn(Optional.of(mock(Deck.class)));
        Card good = TestCards.finished(PENDING_REVIEW);
        Card failed = TestCards.card(FAILED);
        when(cards.findByDeckIdAndUserIdAndStatusInOrderById(eq(3L), eq(7L), any())).thenReturn(List.of(good, failed));

        // A card that was not on the screen stays as it is.
        assertThat(service.approveAllOfDeck(3L, List.of(99L)).approved()).isZero();
        assertThat(service.approveAllOfDeck(3L, List.of(1L)).approved()).isEqualTo(1);
        assertThat(good.getStatus()).isEqualTo(APPROVED);
        assertThat(service.approveAllOfDeck(3L, null).leftOut()).hasSize(1);

        assertThat(service.retryAllOfDeck(3L).retried()).isEqualTo(1);
        assertThat(failed.getStatus()).isEqualTo(NEW);
    }

    @Test
    void unknownNumbersAreNotFound() {
        when(cards.findByIdAndUserId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.approve(5L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.approveAll(5L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.retryAll(5L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.approveAllOfDeck(5L, null)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.retryAllOfDeck(5L)).isInstanceOf(NotFoundException.class);
    }

    // ---------- helpers ----------

    private Card stored(Card card) {
        when(cards.findByIdAndUserId(1L, 7L)).thenReturn(Optional.of(card));
        return card;
    }

    private void batch(Card... content) {
        when(cards.findByBatchIdAndUserIdOrderById(2L, 7L)).thenReturn(List.copyOf(Arrays.asList(content)));
    }

    private static Card misspelled(String suggestion) {
        Card card = TestCards.card(PENDING_REVIEW);
        card.setProblem(CardProblem.UNKNOWN_WORD);
        card.setSuggestion(suggestion);
        return card;
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(ConflictException.class).hasMessage(message);
    }
}
