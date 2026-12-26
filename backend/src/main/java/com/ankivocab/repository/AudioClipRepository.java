package com.ankivocab.repository;

import com.ankivocab.entity.AudioClip;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AudioClipRepository extends JpaRepository<AudioClip, Long> {
}
