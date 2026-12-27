package com.ankivocab.repository;

import com.ankivocab.entity.CardSnapshot;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CardSnapshotRepository extends JpaRepository<CardSnapshot, Long> {

    Optional<CardSnapshot> findFirstByCardIdOrderByIdDesc(Long cardId);

    void deleteByCardId(Long cardId);

    /** Which of these cards have an earlier version. */
    @Query("select distinct s.card.id from CardSnapshot s where s.card.id in :cardIds")
    Set<Long> findCardsWithSnapshots(@Param("cardIds") Collection<Long> cardIds);
}
