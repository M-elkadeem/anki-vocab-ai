package com.ankivocab.service;

import static com.ankivocab.entity.CardStatus.APPROVED;
import static com.ankivocab.entity.CardStatus.NEW;
import static com.ankivocab.entity.CardStatus.PENDING_REVIEW;
import static com.ankivocab.entity.CardStatus.PUSHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.exception.ConflictException;
import com.ankivocab.repository.CardStatusHistoryRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

/** Tries random lists of moves, as if somebody clicked every button in any order. */
class CardWorkflowPropertyTest {

    @Property
    void noOrderOfMovesBreaksTheRules(@ForAll @Size(max = 40) List<CardStatus> moves) {
        List<CardStatusHistory> history = new ArrayList<>();
        List<Object> events = new ArrayList<>();
        CardStatusHistoryRepository repository = mock();
        when(repository.save(any())).thenAnswer(call -> {
            history.add(call.getArgument(0));
            return call.getArgument(0);
        });
        CardWorkflow workflow = new CardWorkflow(repository, events::add);
        Card card = TestCards.card(NEW);

        for (CardStatus next : moves) {
            CardStatus before = card.getStatus();
            int entries = history.size();
            card.setNextRetryAt(Instant.EPOCH);
            try {
                workflow.move(card, next);
                assertThat(card.getStatus()).isEqualTo(next);
                assertThat(card.getNextRetryAt()).isNull();
                assertThat(history).hasSize(entries + 1);
            } catch (ConflictException refused) {
                assertThat(before.canBecome(next)).isFalse();
                assertThat(refused).hasMessage("A card with status " + before + " cannot become " + next);
                assertThat(card.getStatus()).isEqualTo(before);
                assertThat(history).hasSize(entries);
            }
        }

        CardStatus expected = NEW;
        for (CardStatusHistory entry : history) {
            assertThat(entry.getOldStatus()).as("the history has no gap").isEqualTo(expected);
            expected = entry.getNewStatus();
            // The most important promises to the user, written without the table in CardStatus.
            assertThat(entry.getOldStatus()).as("a sent card never changes again").isNotEqualTo(PUSHED);
            if (expected == PUSHED) {
                assertThat(entry.getOldStatus()).as("only approved cards are sent").isEqualTo(APPROVED);
            }
            if (expected == APPROVED) {
                assertThat(entry.getOldStatus()).as("only reviewed cards are approved").isEqualTo(PENDING_REVIEW);
            }
        }
        assertThat(card.getStatus()).isEqualTo(expected);
        assertThat(events).as("the workers are told about every waiting card")
                .hasSize((int) history.stream().filter(entry -> entry.getNewStatus() == NEW).count());
    }
}
