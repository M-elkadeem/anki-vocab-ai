package com.ankivocab.repository;

import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CardRepository extends JpaRepository<Card, Long> {

    Optional<Card> findByIdAndUserId(Long id, Long userId);

    Page<Card> findByBatchIdAndUserId(Long batchId, Long userId, Pageable pageable);

    /** One page of the user's cards. A null filter means "any". */
    @Query("""
            select c from Card c
            where c.user.id = :userId
              and c.status in :statuses
              and (:deckId is null or c.deck.id = :deckId)
              and (:batchId is null or c.batch.id = :batchId)
            """)
    Page<Card> search(@Param("userId") Long userId,
                      @Param("statuses") Collection<CardStatus> statuses,
                      @Param("deckId") Long deckId,
                      @Param("batchId") Long batchId,
                      Pageable pageable);

    /** The progress of a batch. A status that no card has is left out. */
    @Query("""
            select new com.ankivocab.repository.StatusCount(c.status, count(c))
            from Card c
            where c.batch.id = :batchId and c.user.id = :userId
            group by c.status
            """)
    List<StatusCount> countByStatus(@Param("batchId") Long batchId, @Param("userId") Long userId);

    List<Card> findByBatchIdAndUserIdOrderById(Long batchId, Long userId);

    List<Card> findByStatusInOrderById(Collection<CardStatus> statuses);

    /**
     * Finds the oldest waiting card and locks its row. SKIP LOCKED passes over cards that another worker
     * is taking at this moment, so two workers never get the same card and never wait for each other.
     */
    @Query(value = "select id from cards where status = 'NEW' order by id limit 1 for update skip locked",
            nativeQuery = true)
    Optional<Long> lockNextWaitingCard();

    /** Another transaction that asks for the same lock waits until this one has ended. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Card c where c.id = :id and c.user.id = :userId")
    Optional<Card> lockByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    List<Card> findByDeckIdAndUserIdAndStatusInOrderById(Long deckId, Long userId, Collection<CardStatus> statuses);

    List<Card> findByDeckIdAndUserIdAndStatusOrderById(Long deckId, Long userId, CardStatus status);

    boolean existsByUserIdAndAnkiNoteIdAndIdNot(Long userId, Long ankiNoteId, Long id);

    @Query("select c.ankiNoteId from Card c where c.user.id = :userId and c.ankiNoteId is not null")
    List<Long> findAnkiNoteIds(@Param("userId") Long userId);

    @Query("select c.normalizedWord from Card c where c.deck.id = :deckId")
    List<String> findWords(@Param("deckId") Long deckId);

    /** Failed cards whose pause is over. Another program that takes the same cards does not get in the way. */
    @Query(value = """
            select * from cards where status = 'FAILED' and next_retry_at <= now()
            order by next_retry_at limit :limit for update skip locked
            """, nativeQuery = true)
    List<Card> lockCardsToRetry(@Param("limit") int limit);

    long countByBatchIdAndUserIdAndStatusAndNextRetryAtNotNull(Long batchId, Long userId, CardStatus status);

    boolean existsByStatus(CardStatus status);

    /** Counts one AI change. Returns 0 if the card is at the limit. */
    @Transactional
    @Modifying
    @Query(value = "update cards set ai_changes = ai_changes + 1 where id = :id and ai_changes < :limit",
            nativeQuery = true)
    int reserveAiChange(@Param("id") Long id, @Param("limit") int limit);

    /** Gives an AI change back after the AI did not answer. */
    @Transactional
    @Modifying
    @Query(value = "update cards set ai_changes = ai_changes - 1 where id = :id and ai_changes > 0",
            nativeQuery = true)
    void returnAiChange(@Param("id") Long id);

    /** Which of these words the deck already has. */
    @Query("select c.normalizedWord from Card c where c.deck.id = :deckId and c.normalizedWord in :words")
    Set<String> findExistingWords(@Param("deckId") Long deckId, @Param("words") Collection<String> words);
}
