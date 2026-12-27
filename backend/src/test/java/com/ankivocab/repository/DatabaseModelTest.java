package com.ankivocab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ankivocab.TestcontainersConfiguration;
import com.ankivocab.entity.Batch;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.entity.LanguageLevel;
import com.ankivocab.entity.User;
import jakarta.persistence.EntityManager;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/** Runs against a real PostgreSQL. Each test is rolled back at the end. */
@DataJpaTest
@Import(TestcontainersConfiguration.class)
class DatabaseModelTest {

    @Autowired private UserRepository users;
    @Autowired private DeckCollectionRepository collections;
    @Autowired private DeckRepository decks;
    @Autowired private BatchRepository batches;
    @Autowired private CardRepository cards;
    @Autowired private CardStatusHistoryRepository history;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    private User anna;
    private DeckCollection book;
    private Deck lektion7;
    private Batch batch;

    @BeforeEach
    void setUp() {
        anna = users.save(new User("anna@example.com", "hash"));
        book = collections.save(new DeckCollection(anna, "German book A1"));
        lektion7 = decks.save(deck(anna, book, "Lektion 7"));
        batch = batches.save(new Batch(lektion7));
    }

    @Test
    void savesAndReloadsACard() {
        Card card = new Card(batch, "  Haus ");
        card.editContent("house", "Das Haus ist groß.", "noun", "das Haus, die Häuser");
        Long id = cards.saveAndFlush(card).getId();
        entityManager.clear();

        Card found = cards.findByIdAndUserId(id, anna.getId()).orElseThrow();
        assertThat(found.getWord()).isEqualTo("Haus");
        assertThat(found.getMeaning()).isEqualTo("house");
        assertThat(found.getExampleSentence()).isEqualTo("Das Haus ist groß.");
        assertThat(found.getWordType()).isEqualTo("noun");
        assertThat(found.getNotes()).isEqualTo("das Haus, die Häuser");
        assertThat(found.getStatus()).isEqualTo(CardStatus.NEW);
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getDeck().getLearningLanguage()).isEqualTo("de");
        assertThat(found.getDeck().getLevel()).isEqualTo(LanguageLevel.A1);
        assertThat(found.getDeck().getCollection().getName()).isEqualTo("German book A1");
    }

    @Test
    void emailIsStoredInLowerCaseAndIsUnique() {
        assertThat(users.save(new User(" Ben@Example.com ", "hash")).getEmail()).isEqualTo("ben@example.com");
        assertThatThrownBy(() -> users.saveAndFlush(new User("ANNA@example.com", "hash")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_users_email");
    }

    @Test
    void sameWordTwiceInOneDeckIsRejectedEvenFromAnotherBatch() {
        cards.saveAndFlush(new Card(batch, "Haus"));
        Batch secondBatch = batches.save(new Batch(lektion7));

        assertThatThrownBy(() -> cards.saveAndFlush(new Card(secondBatch, " Haus ")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_cards_user_deck_word");
    }

    @Test
    void sameWordInTwoDecksIsAllowed() {
        cards.saveAndFlush(new Card(batch, "Haus"));
        Deck lektion8 = decks.save(deck(anna, book, "Lektion 8"));

        assertThat(cards.saveAndFlush(new Card(batches.save(new Batch(lektion8)), "Haus")).getId()).isNotNull();
    }

    @Test
    void collectionNameIsUniquePerUser() {
        User ben = users.save(new User("ben@example.com", "hash"));
        collections.saveAndFlush(new DeckCollection(ben, "German book A1"));

        assertThatThrownBy(() -> collections.saveAndFlush(new DeckCollection(anna, "German book A1")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_collections_user_name");
    }

    @Test
    void deckNameIsUniqueInsideACollection() {
        DeckCollection travel = collections.save(new DeckCollection(anna, "Travel"));
        decks.saveAndFlush(deck(anna, travel, "Lektion 7"));

        assertThatThrownBy(() -> decks.saveAndFlush(deck(anna, book, "Lektion 7")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_decks_collection_name");
    }

    @Test
    void deletingACollectionKeepsItsDecksAndCardsEvenWhenDeckNamesClash() {
        Deck ungrouped = decks.save(deck(anna, null, "Lektion 7"));
        Long cardId = cards.saveAndFlush(new Card(batch, "Haus")).getId();
        entityManager.clear();

        collections.deleteById(book.getId());
        collections.flush();
        entityManager.clear();

        Deck kept = decks.findById(lektion7.getId()).orElseThrow();
        assertThat(kept.getCollection()).isNull();
        assertThat(kept.getUser().getId()).isEqualTo(anna.getId());
        assertThat(cards.findById(cardId)).isPresent();
        assertThat(decks.findById(ungrouped.getId())).isPresent();
    }

    @Test
    void deckCannotJoinAnotherUsersCollection() {
        User ben = users.save(new User("ben@example.com", "hash"));

        assertThatThrownBy(() -> decks.saveAndFlush(deck(ben, book, "Sneaky")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_decks_collection");
    }

    @Test
    void cardCannotBelongToAnotherUserThanItsDeck() {
        User ben = users.saveAndFlush(new User("ben@example.com", "hash"));

        assertThatThrownBy(() -> jdbc.update("""
                insert into cards (user_id, deck_id, batch_id, word, normalized_word, status)
                values (?, ?, ?, 'Haus', 'Haus', 'NEW')
                """, ben.getId(), lektion7.getId(), batch.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_cards_deck");
    }

    @Test
    void databaseRejectsAnUnknownStatus() {
        Long id = cards.saveAndFlush(new Card(batch, "Haus")).getId();

        assertThatThrownBy(() -> jdbc.update("update cards set status = 'LOST' where id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_cards_status");
    }

    @Test
    void everyJavaStatusIsAcceptedByTheDatabase() {
        for (CardStatus status : CardStatus.values()) {
            Card card = new Card(batch, "word " + status);
            card.setStatus(status);
            Card saved = cards.saveAndFlush(card);
            history.saveAndFlush(new CardStatusHistory(saved, status, status));
        }
        assertThat(cards.count()).isEqualTo(CardStatus.values().length);
    }

    @Test
    void secondOfTwoSimultaneousEditsIsRefused() {
        Long id = cards.saveAndFlush(new Card(batch, "Haus")).getId();
        entityManager.clear();

        // Two people open the same version of the card.
        Card firstCopy = cards.findById(id).orElseThrow();
        entityManager.detach(firstCopy);
        Card secondCopy = cards.findById(id).orElseThrow();
        entityManager.detach(secondCopy);

        firstCopy.editContent("house", null, null, null);
        cards.saveAndFlush(firstCopy);

        secondCopy.editContent("home", null, null, null);
        assertThatThrownBy(() -> cards.saveAndFlush(secondCopy))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        entityManager.clear();
        assertThat(cards.findById(id).orElseThrow().getMeaning()).isEqualTo("house");
    }

    @Test
    void searchFiltersPagesAndHidesOtherUsersCards() {
        for (String word : new String[] {"Apfel", "Brot", "Hund"}) {
            cards.save(new Card(batch, word));
        }
        Card approved = new Card(batch, "Katze");
        approved.setStatus(CardStatus.APPROVED);
        cards.save(approved);
        User ben = users.save(new User("ben@example.com", "hash"));
        Deck bensDeck = decks.save(deck(ben, null, "Ben's deck"));
        cards.saveAndFlush(new Card(batches.save(new Batch(bensDeck)), "Geheim"));

        PageRequest firstTwo = PageRequest.of(0, 2, Sort.by("word"));
        Page<Card> page = cards.search(anna.getId(), Set.of(CardStatus.NEW), lektion7.getId(), null, firstTwo);
        assertThat(page.getContent()).extracting(Card::getWord).containsExactly("Apfel", "Brot");
        assertThat(page.getTotalElements()).isEqualTo(3);

        assertThat(cards.search(anna.getId(), Set.of(CardStatus.values()), null, null, firstTwo).getTotalElements()).isEqualTo(4);
        assertThat(cards.search(anna.getId(), Set.of(CardStatus.values()), bensDeck.getId(), null, firstTwo)).isEmpty();
        assertThat(cards.findByBatchIdAndUserId(batch.getId(), anna.getId(), firstTwo).getTotalElements())
                .isEqualTo(4);
        assertThat(cards.findByBatchIdAndUserId(batch.getId(), ben.getId(), firstTwo)).isEmpty();
    }

    @Test
    void countsTheCardsOfABatchPerStatus() {
        cards.save(new Card(batch, "Apfel"));
        cards.save(new Card(batch, "Brot"));
        Card failed = new Card(batch, "Hund");
        failed.setStatus(CardStatus.FAILED);
        cards.saveAndFlush(failed);

        assertThat(cards.countByStatus(batch.getId(), anna.getId())).containsExactlyInAnyOrder(
                new StatusCount(CardStatus.NEW, 2), new StatusCount(CardStatus.FAILED, 1));
    }

    @Test
    void historyIsReturnedOldestFirst() {
        Card card = cards.save(new Card(batch, "Haus"));
        history.save(new CardStatusHistory(card, null, CardStatus.NEW));
        history.saveAndFlush(new CardStatusHistory(card, CardStatus.NEW, CardStatus.GENERATING));

        assertThat(history.findByCardIdOrderById(card.getId()))
                .extracting(CardStatusHistory::getNewStatus)
                .containsExactly(CardStatus.NEW, CardStatus.GENERATING);
    }

    private static Deck deck(User user, DeckCollection collection, String name) {
        return new Deck(user, collection, name, "de", "en", LanguageLevel.A1);
    }
}
