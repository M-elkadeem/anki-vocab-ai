package com.ankivocab.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @Schema(example = "anna@example.com")
        @NotNull
        @Size(max = 254)
        @Email
        @Pattern(regexp = "[\\x21-\\x7E]+", message = "must only contain letters, digits and common symbols")
        String email,

        @Schema(description = "At least 8 characters. At most 72 bytes, the limit of BCrypt.",
                example = "correct-horse-battery")
        @NotNull
        @Size(min = 8, message = "must be at least 8 characters long")
        @MaxUtf8Bytes(72)
        String password) {

    /** Leaves the password out, so it cannot end up in a log. */
    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + "]";
    }
}
