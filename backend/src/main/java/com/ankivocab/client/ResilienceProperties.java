package com.ankivocab.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under app.resilience.
 *
 * @param minimumCalls  a circuit does not open before this number of calls
 * @param aiPause       how long the AI service is left alone after too many failures
 * @param ankiPause     the same for Anki; shorter, because the user is probably opening it right now
 * @param aiCallsPerSecond the highest speed for calls that ask the AI for text
 */
@ConfigurationProperties("app.resilience")
public record ResilienceProperties(int minimumCalls, Duration aiPause, Duration ankiPause, int aiCallsPerSecond) {
}
