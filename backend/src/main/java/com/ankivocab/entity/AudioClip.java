package com.ankivocab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

/** One MP3. It has its own table, so that loading a list of cards does not load the sounds. */
@Entity
@Table(name = "audio_clips")
public class AudioClip {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private byte[] mp3;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AudioClip() {
        // required by JPA
    }

    public AudioClip(byte[] mp3) {
        this.mp3 = mp3;
    }

    public Long getId() {
        return id;
    }

    public byte[] getMp3() {
        return mp3;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
