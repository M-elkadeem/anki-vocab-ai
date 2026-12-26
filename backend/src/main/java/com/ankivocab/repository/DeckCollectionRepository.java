package com.ankivocab.repository;

import com.ankivocab.entity.DeckCollection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeckCollectionRepository extends JpaRepository<DeckCollection, Long> {

    List<DeckCollection> findByUserIdOrderByName(Long userId);

    Optional<DeckCollection> findByIdAndUserId(Long id, Long userId);
}
