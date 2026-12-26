package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record RetryResponse(@Schema(description = "How many cards are tried again") int retried) {
}
