package com.ankivocab.repository;

import com.ankivocab.entity.CardStatusHistory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CardStatusHistoryRepository extends JpaRepository<CardStatusHistory, Long> {

    /** Oldest change first. */
    List<CardStatusHistory> findByCardIdOrderById(Long cardId);
}
