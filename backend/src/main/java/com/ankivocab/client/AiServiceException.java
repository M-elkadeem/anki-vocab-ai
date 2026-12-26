package com.ankivocab.client;

/** The AI service cannot do its work. The message is written for the user. */
public class AiServiceException extends RuntimeException {

    private final String code;

    public AiServiceException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** The error code of the AI service, for example ai_rate_limited. */
    public String getCode() {
        return code;
    }
}
