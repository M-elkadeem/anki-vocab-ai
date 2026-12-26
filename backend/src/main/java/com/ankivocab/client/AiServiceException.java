package com.ankivocab.client;

/** The AI service cannot do its work. The message is written for the user. */
public class AiServiceException extends RuntimeException {

    /** The call was not made, because the service is being left alone after too many failures. */
    static final String PAUSED = "paused";

    private final String code;
    private final boolean retryable;

    public AiServiceException(String code, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }

    /** True if the same request can work later, for example after a time-out. */
    public boolean isRetryable() {
        return retryable;
    }

    public boolean isPaused() {
        return PAUSED.equals(code);
    }

    /** The error code of the AI service, for example ai_rate_limited. */
    public String getCode() {
        return code;
    }
}
