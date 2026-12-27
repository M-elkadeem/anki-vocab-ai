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
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.BatchRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardSnapshotRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The user's decisions about a card or a whole batch. */
@Service
@Transactional
public class CardReviewService {

    private final CardRepository cards;
    private final BatchRepository batches;
    private final CardSnapshotRepository snapshots;
    private final OwnCards ownCards;
    private final CurrentUser currentUser;
    private final CardWorkflow workflow;
    private final ApiMapper mapper;

    public CardReviewService(CardRepository cards, BatchRepository batches, CardSnapshotRepository snapshots,
                             OwnCards ownCards, CurrentUser currentUser, CardWorkflow workflow, ApiMapper mapper) {
        this.cards = cards;
        this.batches = batches;
        this.snapshots = snapshots;
        this.ownCards = ownCards;
        this.currentUser = currentUser;
        this.workflow = workflow;
        this.mapper = mapper;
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

    /** Approves every finished card without a problem. */
    public ApproveAllResponse approveAll(Long batchId) {
        int approved = 0;
        List<LeftOut> leftOut = new ArrayList<>();
        for (Card card : cardsOf(batchId)) {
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

    /** Tries all cards of a batch again that failed or have no audio. */
    public RetryResponse retryAll(Long batchId) {
        List<Card> toRetry = cardsOf(batchId).stream().filter(CardReviewService::canBeRetried).toList();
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
        return card.getStatus() == CardStatus.FAILED
                || card.getStatus() == CardStatus.PENDING_REVIEW && card.getProblem() == CardProblem.NO_AUDIO;
    }

    private CardResponse move(Card card, CardStatus next) {
        workflow.move(card, next);
        // Flush now, so that the response contains the new version number.
        return mapper.toResponse(cards.saveAndFlush(card));
    }
}
