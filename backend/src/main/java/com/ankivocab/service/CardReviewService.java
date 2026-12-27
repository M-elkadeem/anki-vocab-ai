package com.ankivocab.service;

import com.ankivocab.dto.ApproveAllResponse;
import com.ankivocab.dto.ApproveAllResponse.LeftOut;
import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.RetryResponse;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardProblem;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.WordNormalizer;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.repository.BatchRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardSnapshotRepository;
import com.ankivocab.repository.DeckRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The user's decisions about a card or a whole batch. */
@Service
@Transactional
public class CardReviewService {

    private static final Set<CardStatus> UNDECIDED = Set.of(CardStatus.NEW, CardStatus.GENERATING,
            CardStatus.GENERATED, CardStatus.PENDING_REVIEW, CardStatus.FAILED);

    private final CardRepository cards;
    private final BatchRepository batches;
    private final DeckRepository decks;
    private final CardSnapshotRepository snapshots;
    private final OwnCards ownCards;
    private final CurrentUser currentUser;
    private final CardWorkflow workflow;
    private final CardResponses responses;

    public CardReviewService(CardRepository cards, BatchRepository batches, DeckRepository decks,
                             CardSnapshotRepository snapshots,
                             OwnCards ownCards, CurrentUser currentUser, CardWorkflow workflow, CardResponses responses) {
        this.cards = cards;
        this.batches = batches;
        this.decks = decks;
        this.snapshots = snapshots;
        this.ownCards = ownCards;
        this.currentUser = currentUser;
        this.workflow = workflow;
        this.responses = responses;
    }

    public CardResponse approve(Long id) {
        Card card = ownCards.find(id);
        if (card.getStatus() == CardStatus.PENDING_REVIEW && !card.getText().isComplete()) {
            throw new ConflictException(card.getProblem() == CardProblem.UNKNOWN_WORD
                    ? "Accept the suggestion, write the card yourself or reject it"
                    : "The card needs a meaning and an example sentence first");
        }
        return move(card, CardStatus.APPROVED);
    }

    public CardResponse reject(Long id) {
        return move(ownCards.find(id), CardStatus.REJECTED);
    }

    /** Takes back an approval or a rejection. */
    public CardResponse reopen(Long id) {
        return move(ownCards.find(id), CardStatus.PENDING_REVIEW);
    }

    /** Makes what is missing: everything for a failed card, or only the audio. */
    public CardResponse retry(Long id) {
        Card card = ownCards.find(id);
        if (!canBeRetried(card)) {
            throw new ConflictException("Nothing is missing on this card. To get another text, ask the AI for a new version");
        }
        card.setFailedAttempts(0);
        return move(card, CardStatus.NEW);
    }

    /** Replaces the misspelled word and has the card made again. */
    public CardResponse acceptSuggestion(Long id) {
        Card card = ownCards.find(id);
        String suggestion = card.getSuggestion();
        if (card.getStatus() != CardStatus.PENDING_REVIEW || suggestion == null) {
            throw new ConflictException("This card has no suggestion");
        }
        if (!cards.findExistingWords(card.getDeck().getId(), Set.of(WordNormalizer.normalize(suggestion))).isEmpty()) {
            throw new ConflictException("The deck already has a card for \"" + suggestion + "\". You can reject this one");
        }
        snapshots.deleteByCardId(id);
        card.correctWord(suggestion);
        return move(card, CardStatus.NEW);
    }

    /** Approves every finished card of a batch without a problem. */
    public ApproveAllResponse approveAll(Long batchId) {
        return approveAll(cardsOf(batchId));
    }

    /** The same for everything in a deck that is not decided yet. With cardIds, only for these cards. */
    public ApproveAllResponse approveAllOfDeck(Long deckId, Collection<Long> cardIds) {
        List<Card> undecided = undecidedCardsOf(deckId);
        return approveAll(cardIds == null ? undecided
                : undecided.stream().filter(card -> cardIds.contains(card.getId())).toList());
    }

    private ApproveAllResponse approveAll(List<Card> toApprove) {
        int approved = 0;
        List<LeftOut> leftOut = new ArrayList<>();
        for (Card card : toApprove) {
            String reason = whyNotReady(card);
            if (reason != null) {
                leftOut.add(new LeftOut(card.getId(), card.getWord(), reason));
            } else if (card.getStatus() == CardStatus.PENDING_REVIEW) {
                workflow.move(card, CardStatus.APPROVED);
                approved++;
            }
        }
        return new ApproveAllResponse(approved, leftOut);
    }

    /** Makes again what is missing on the cards of a batch. */
    public RetryResponse retryAll(Long batchId) {
        return retryAll(cardsOf(batchId));
    }

    public RetryResponse retryAllOfDeck(Long deckId) {
        return retryAll(undecidedCardsOf(deckId));
    }

    private RetryResponse retryAll(List<Card> all) {
        List<Card> toRetry = all.stream().filter(CardReviewService::canBeRetried).toList();
        toRetry.forEach(card -> {
            card.setFailedAttempts(0);
            workflow.move(card, CardStatus.NEW);
        });
        return new RetryResponse(toRetry.size());
    }

    private List<Card> cardsOf(Long batchId) {
        Long userId = currentUser.get().getId();
        batches.findByIdAndUserId(batchId, userId).orElseThrow(() -> new NotFoundException("Batch", batchId));
        return cards.findByBatchIdAndUserIdOrderById(batchId, userId);
    }

    private List<Card> undecidedCardsOf(Long deckId) {
        Long userId = currentUser.get().getId();
        decks.findByIdAndUserId(deckId, userId).orElseThrow(() -> new NotFoundException("Deck", deckId));
        return cards.findByDeckIdAndUserIdAndStatusInOrderById(deckId, userId, UNDECIDED);
    }

    /** Null if the card is ready or already decided. */
    private static String whyNotReady(Card card) {
        if (card.getStatus().isInProgress()) {
            return "It is still being made";
        }
        if (card.getStatus() == CardStatus.FAILED) {
            return "It failed: " + card.getFailureReason();
        }
        if (card.getStatus() != CardStatus.PENDING_REVIEW) {
            return null;
        }
        if (card.getProblem() == CardProblem.UNKNOWN_WORD) {
            return card.getSuggestion() == null ? "The word is unknown"
                    : "The word is unknown. Did you mean \"" + card.getSuggestion() + "\"?";
        }
        if (card.getProblem() == CardProblem.NO_AUDIO) {
            return "The audio is missing";
        }
        return card.getText().isComplete() ? null : "The meaning or the sentence is missing";
    }

    private static boolean canBeRetried(Card card) {
        // A failed card that was rejected and taken back is waiting for the user without any text.
        return card.getStatus() == CardStatus.FAILED || card.getStatus() == CardStatus.PENDING_REVIEW
                && (card.getProblem() == CardProblem.NO_AUDIO
                    || card.getProblem() == null && !card.getText().isComplete());
    }

    private CardResponse move(Card card, CardStatus next) {
        workflow.move(card, next);
        // Flush now, so that the response contains the new version number.
        return responses.of(cards.saveAndFlush(card));
    }
}
