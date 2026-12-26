package com.ankivocab.dto;

import java.time.Instant;

/** Never contains the password hash. */
public record UserResponse(Long id, String email, Instant createdAt) {
}
