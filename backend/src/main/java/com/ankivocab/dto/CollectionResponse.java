package com.ankivocab.dto;

import java.time.Instant;

public record CollectionResponse(Long id, String name, Instant createdAt) {
}
