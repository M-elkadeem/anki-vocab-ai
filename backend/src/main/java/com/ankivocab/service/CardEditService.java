package com.ankivocab.service;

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
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardText;
import com.ankivocab.entity.Deck;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.exception.UnusableRequestException;
import com.ankivocab.mapper.ApiMapper;
import com.ankivocab.repository.AudioClipRepository;
import com.ankivocab.repository.CardRepository;
import com.ankivocab.repository.CardSnapshotRepository;
import com.ankivocab.service.CardAudio.Sound;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Changes the content of a card, by hand or with the AI. Each change has three steps: read the card, do the
 * slow calls without a transaction, then save if nobody changed the card in the meantime.
 */
@Service
public class CardEditService {

    public static final int MAX_AI_CHANGES = 10;

    /** A copy of the card from the first step. */
    private record Draft(Long id, long version, CardStatus status, CardProblem problem, CardText text, String word,
                         String spokenWord, Languages languages, boolean hasWordAudio, boolean hasSentenceAudio) {
    }

    private final CardRepository cards;
    private final CardSnapshotRepository snapshots;
    private final AudioClipRepository clips;
    private final OwnCards ownCards;
    private final CardWorkflow workflow;
    private final AiServiceClient ai;
    private final CardAudio audio;
    private final ApiMapper mapper;
    private final TransactionTemplate transaction;

    public CardEditService(CardRepository cards, CardSnapshotRepository snapshots, AudioClipRepository clips,
                           OwnCards ownCards, CardWorkflow workflow, AiServiceClient ai, CardAudio audio,
                           ApiMapper mapper, PlatformTransactionManager transactions) {
        this.cards = cards;
        this.snapshots = snapshots;
        this.clips = clips;
        this.ownCards = ownCards;
        this.workflow = workflow;
        this.ai = ai;
        this.audio = audio;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
    }

    public CardResponse update(Long id, UpdateCardRequest request) {
        Draft draft = read(id);
        // Catches an edit based on an old copy. The check in save catches a change during the slow calls.
        if (draft.version() != request.version()) {
            throw changedMeanwhile();
        }
        CardText old = draft.text();
        return save(draft, new CardText(
                newValue(request.meaning(), old.meaning()),
                newValue(request.exampleSentence(), old.exampleSentence()),
                newValue(request.wordType(), old.wordType()),
                newValue(request.notes(), old.notes())));
    }

    /** The AI writes a new version of the card. */
    public CardResponse writeNewVersion(Long id) {
        return changeWithAi(id, null);
    }

    /** The AI changes the card as the user asks. */
    public CardResponse askAi(Long id, String request) {
        return changeWithAi(id, request.strip());
    }

    private CardResponse changeWithAi(Long id, String request) {
        Draft draft = read(id);
        if (draft.status() != CardStatus.PENDING_REVIEW || !draft.text().isComplete()) {
            throw new ConflictException(draft.problem() == CardProblem.UNKNOWN_WORD
                    ? "Accept the suggestion or reject the card first"
                    : "The AI can only change a finished card. Use retry for this one");
        }
        // Counted before the call, so that many requests at once cannot pass the limit.
        if (cards.reserveAiChange(id, MAX_AI_CHANGES) == 0) {
            throw new ConflictException("The AI has already changed this card " + MAX_AI_CHANGES
                    + " times. You can still edit it by hand");
        }
        RevisedCard revised;
        try {
            revised = ai.revise(draft.word(), draft.text(), draft.languages(), request);
        } catch (AiServiceException e) {
            cards.returnAiChange(id);
            throw e;
        }
        if (!revised.fitsCard()) {
            throw new UnusableRequestException("The AI can only change this card. Try for example: "
                    + "\"make the meaning shorter\" or \"use a sentence about work\"");
        }
        return save(draft, revised.text());
    }

    /** Goes back to the content before the last change. */
    public CardResponse undo(Long id) {
        return inTransaction(() -> {
            Card card = ownCards.find(id);
            requireEditable(card);
            CardSnapshot previous = snapshots.findFirstByCardIdOrderByIdDesc(id)
                    .orElseThrow(() -> new ConflictException("There is nothing to undo"));
            card.setText(previous.getText());
            card.setSentenceAudio(previous.getSentenceAudio());
            card.setProblem(previous.getProblem());
            snapshots.delete(previous);
            return mapper.toResponse(cards.saveAndFlush(card));
        });
    }

    private Draft read(Long id) {
        return inTransaction(() -> {
            Card card = ownCards.find(id);
            requireEditable(card);
            Deck deck = card.getDeck();
            return new Draft(id, card.getVersion(), card.getStatus(), card.getProblem(), card.getText(),
                    card.getWord(), card.getSpokenWord(),
                    new Languages(deck.getLearningLanguage(), deck.getMeaningLanguage(), deck.getLevel()),
                    card.getWordAudio() != null, card.getSentenceAudio() != null);
        });
    }

    private CardResponse save(Draft draft, CardText text) {
        boolean sameSentence = Objects.equals(text.exampleSentence(), draft.text().exampleSentence());
        String language = draft.languages().learning();
        // Only what is missing or outdated. A card without a meaning is not ready for audio.
        Sound word = draft.hasWordAudio() || !text.isComplete() ? Sound.NONE
                : audio.speak(draft.spokenWord() == null ? draft.word() : draft.spokenWord(), language);
        Sound sentence = sameSentence && draft.hasSentenceAudio() ? Sound.NONE
                : audio.speak(text.exampleSentence(), language);

        return inTransaction(() -> {
            Card card = ownCards.find(draft.id());
            if (card.getVersion() != draft.version()) {
                throw changedMeanwhile();
            }
            if (!text.equals(draft.text())) {
                snapshots.save(new CardSnapshot(card));
                card.setText(text);
            }
            if (word.mp3() != null) {
                card.setWordAudio(clips.save(new AudioClip(word.mp3())));
            }
            if (sentence.mp3() != null) {
                card.setSentenceAudio(clips.save(new AudioClip(sentence.mp3())));
            } else if (!sameSentence) {
                card.setSentenceAudio(null);
            }
            if (word.failed() || sentence.failed()) {
                card.setProblem(CardProblem.NO_AUDIO);
            } else if (card.getProblem() != CardProblem.UNKNOWN_WORD || text.isComplete()) {
                // Whoever writes the content by hand knows that the word exists.
                card.setProblem(null);
            }
            if (card.getStatus() == CardStatus.FAILED && text.isComplete()) {
                card.setFailureReason(null);
                card.setFailedAttempts(0);
                workflow.move(card, CardStatus.PENDING_REVIEW);
            }
            // Flush now, so that the response contains the new version number.
            return mapper.toResponse(cards.saveAndFlush(card));
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }

    private static void requireEditable(Card card) {
        if (!card.getStatus().isEditable()) {
            throw new ConflictException("A card with status " + card.getStatus() + " cannot be changed");
        }
    }

    private static ConflictException changedMeanwhile() {
        return new ConflictException("This card was changed in the meantime. Load it again and repeat your change");
    }

    /** A missing value keeps the old text, and a blank one clears it. */
    private static String newValue(String requested, String current) {
        if (requested == null) {
            return current;
        }
        return requested.isBlank() ? null : requested.strip();
    }
}
