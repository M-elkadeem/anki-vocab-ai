package com.ankivocab.client;

/** Anki did not do what was asked. The message is written for the user. */
public class AnkiException extends RuntimeException {

    private final boolean unreachable;

    private AnkiException(String message, boolean unreachable, Throwable cause) {
        super(message, cause);
        this.unreachable = unreachable;
    }

    static AnkiException unreachable(Throwable cause) {
        return new AnkiException("Anki does not answer. Open Anki on this computer and close its dialogs", true, cause);
    }

    static AnkiException paused() {
        return new AnkiException("Anki did not answer several times. Open Anki, wait 10 seconds and try again",
                true, null);
    }

    static AnkiException notConnected() {
        return new AnkiException("This server cannot reach your Anki. Use the script anki-sync on your computer",
                true, null);
    }

    static AnkiException refused(String reason) {
        return new AnkiException("Anki answered: " + reason, false, null);
    }

    /** True if no request can work at the moment, because Anki is closed or busy. */
    public boolean isUnreachable() {
        return unreachable;
    }
}
