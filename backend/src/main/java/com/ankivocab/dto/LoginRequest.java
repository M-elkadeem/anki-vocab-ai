package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Has no password rules: a password that breaks them is simply a wrong password. */
public record LoginRequest(
        @Schema(example = "anna@example.com")
        @NotNull
        String email,

        @Schema(example = "correct-horse-battery")
        @NotNull
        String password) {

    /** Leaves the password out, so it cannot end up in a log. */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + "]";
    }
}
