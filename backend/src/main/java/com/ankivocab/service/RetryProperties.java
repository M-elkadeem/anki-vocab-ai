package com.ankivocab.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under app.retry. The pauses are firstPause, then each time multiplier times longer. */
@ConfigurationProperties("app.retry")
public record RetryProperties(Duration firstPause, int multiplier, Duration longestPause, int maxAttempts,
                              Duration checkEvery) {
}
