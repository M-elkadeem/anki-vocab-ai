package com.ankivocab.repository;

import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CardRepository extends JpaRepository<Card, Long> {

    Optional<Card> findByIdAndUserId(Long id, Long userId);

    Page<Card> findByBatchIdAndUserId(Long batchId, Long userId, Pageable pageable);

    /** One page of the user's cards. A null status or deckId means "any". */
    @Query("""
            select c from Card c
            where c.user.id = :userId
              and (:status is null or c.status = :status)
              and (:deckId is null or c.deck.id = :deckId)
            """)
    Page<Card> search(@Param("userId") Long userId,
                      @Param("status") CardStatus status,
                      @Param("deckId") Long deckId,
                      Pageable pageable);

    /** The progress of a batch. A status that no card has is left out. */
    @Query("""
            select new com.ankivocab.repository.StatusCount(c.status, count(c))
            from Card c
            where c.batch.id = :batchId and c.user.id = :userId
            group by c.status
            """)
    List<StatusCount> countByStatus(@Param("batchId") Long batchId, @Param("userId") Long userId);

    /** Which of these words the deck already has. */
    @Query("select c.normalizedWord from Card c where c.deck.id = :deckId and c.normalizedWord in :words")
    Set<String> findExistingWords(@Param("deckId") Long deckId, @Param("words") Collection<String> words);
}
