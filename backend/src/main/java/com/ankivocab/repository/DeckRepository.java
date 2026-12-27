package com.ankivocab.repository;

import com.ankivocab.entity.Deck;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeckRepository extends JpaRepository<Deck, Long> {

    List<Deck> findByUserIdOrderByName(Long userId);

    List<Deck> findByUserIdOrderById(Long userId);

    Optional<Deck> findByIdAndUserId(Long id, Long userId);

    /** Another transaction that asks for the same lock waits until this one has ended. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Deck d where d.id = :id")
    Optional<Deck> lockById(@Param("id") Long id);
}
