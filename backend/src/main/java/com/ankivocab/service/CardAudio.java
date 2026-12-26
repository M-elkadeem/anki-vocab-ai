package com.ankivocab.service;

import com.ankivocab.client.AiServiceClient;
import com.ankivocab.client.AiServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Makes sounds. A card without sound is still useful, so a problem here never throws. */
@Component
public class CardAudio {

    private static final Logger log = LoggerFactory.getLogger(CardAudio.class);

    /** The mp3 is null if there is none. Failed means that trying again can help. */
    public record Sound(byte[] mp3, boolean failed) {

        static final Sound NONE = new Sound(null, false);
    }

    private final AiServiceClient ai;

    public CardAudio(AiServiceClient ai) {
        this.ai = ai;
    }

    public Sound speak(String text, String language) {
        if (text == null) {
            return Sound.NONE;
        }
        try {
            return new Sound(ai.speak(text, language), false);
        } catch (AiServiceException e) {
            log.warn("No audio: {}", e.getMessage());
            // Some languages have no voice. Trying again would not change that.
            return new Sound(null, !"audio_language_not_supported".equals(e.getCode()));
        }
    }
}
