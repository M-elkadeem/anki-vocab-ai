package com.ankivocab.repository;

import com.ankivocab.entity.CardSnapshot;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CardSnapshotRepository extends JpaRepository<CardSnapshot, Long> {

    Optional<CardSnapshot> findFirstByCardIdOrderByIdDesc(Long cardId);

    void deleteByCardId(Long cardId);
}
