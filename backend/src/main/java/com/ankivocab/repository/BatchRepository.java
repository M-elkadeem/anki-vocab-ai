package com.ankivocab.repository;

import com.ankivocab.entity.Batch;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchRepository extends JpaRepository<Batch, Long> {

    Optional<Batch> findByIdAndUserId(Long id, Long userId);
}
