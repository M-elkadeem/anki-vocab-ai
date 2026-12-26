package com.ankivocab.repository;

import com.ankivocab.entity.Deck;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeckRepository extends JpaRepository<Deck, Long> {

    List<Deck> findByUserIdOrderByName(Long userId);

    List<Deck> findByUserIdOrderById(Long userId);

    Optional<Deck> findByIdAndUserId(Long id, Long userId);
}
