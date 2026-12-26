package com.ankivocab.dto;

/** Patterns shared by the request classes. PostgreSQL cannot store the character U+0000. */
final class TextRules {

    /** At least one visible character. Unlike @NotBlank, this also rejects non-breaking spaces. */
    static final String REQUIRED = "(?Us)[^\\x00]*[^\\s\\x00][^\\x00]*";
    static final String REQUIRED_MESSAGE = "must contain text";

    static final String OPTIONAL = "(?s)[^\\x00]*";
    static final String OPTIONAL_MESSAGE = "contains a character that is not allowed";

    static final String LANGUAGE = "[a-z]{2,3}(-[A-Za-z0-9]{2,8})?";
    static final String LANGUAGE_MESSAGE = "must be a language code such as de, en or zh-CN";

    private TextRules() {
    }
}
