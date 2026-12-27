package com.ankivocab.service;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** Decides when a failed card is tried again. */
@Component
@EnableConfigurationProperties(RetryProperties.class)
class RetryPlan {

    private final RetryProperties properties;

    RetryPlan(RetryProperties properties) {
        this.properties = properties;
    }

    /** The pause after this number of failures in a row. Empty means: give up. */
    Optional<Duration> pauseAfter(int failures) {
        if (failures >= properties.maxAttempts()) {
            return Optional.empty();
        }
        Duration pause = properties.firstPause();
        for (int i = 1; i < failures && pause.compareTo(properties.longestPause()) < 0; i++) {
            pause = pause.multipliedBy(properties.multiplier());
        }
        return Optional.of(spread(pause.compareTo(properties.longestPause()) < 0 ? pause : properties.longestPause()));
    }

    /** The pause when the card was not even tried, because the AI service is being left alone. */
    Duration pauseWhileAiIsPaused() {
        return spread(properties.firstPause());
    }

    /** Up to 20 % longer. Otherwise all cards that failed together would come back at the same moment. */
    private static Duration spread(Duration pause) {
        return pause.plusMillis(ThreadLocalRandom.current().nextLong(pause.toMillis() / 5 + 1));
    }
}
