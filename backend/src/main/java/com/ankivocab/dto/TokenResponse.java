package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record TokenResponse(
        @Schema(description = "Send this in the header: Authorization: Bearer <accessToken>") String accessToken,
        String tokenType,
        @Schema(description = "Seconds until the token expires") long expiresIn) {
}
