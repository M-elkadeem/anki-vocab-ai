package com.ankivocab.client;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import java.time.Duration;
import java.util.List;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The circuit breakers. Like a fuse, each one watches the calls to one outside service. If most of the last
 * calls failed, it opens, and calls are refused at once. After a pause, two test calls decide
 * whether it closes again.
 */
@Component
@EnableConfigurationProperties(ResilienceProperties.class)
public class Circuits {

    private static final Logger log = LoggerFactory.getLogger(Circuits.class);
    private static final int WINDOW = 10;
    private static final int TEST_CALLS = 2;

    private final CircuitBreaker aiText;
    private final CircuitBreaker aiAudio;
    private final CircuitBreaker anki;
    private final RateLimiter aiSpeed;

    public Circuits(ResilienceProperties properties) {
        Predicate<Throwable> aiFailure = e -> e instanceof AiServiceException ai && ai.isRetryable();
        // Text and audio come from different providers, so one can work while the other is down.
        aiText = breaker("ai-text", properties, properties.aiPause(), aiFailure);
        aiAudio = breaker("ai-audio", properties, properties.aiPause(), aiFailure);
        anki = breaker("anki", properties, properties.ankiPause(),
                e -> e instanceof AnkiException a && a.isUnreachable());
        aiSpeed = RateLimiter.of("ai-text", RateLimiterConfig.custom()
                .limitForPeriod(properties.aiCallsPerSecond())
                .limitRefreshPeriod(Duration.ofSeconds(1))
                .timeoutDuration(Duration.ofSeconds(30))
                .build());
    }

    CircuitBreaker aiText() {
        return aiText;
    }

    CircuitBreaker aiAudio() {
        return aiAudio;
    }

    CircuitBreaker anki() {
        return anki;
    }

    RateLimiter aiSpeed() {
        return aiSpeed;
    }

    /** False during the pause after too many failures. */
    public boolean aiAcceptsCalls() {
        return aiText.getState() != CircuitBreaker.State.OPEN;
    }

    public CircuitState aiTextState() {
        return state(aiText);
    }

    public CircuitState aiAudioState() {
        return state(aiAudio);
    }

    public CircuitState ankiState() {
        return state(anki);
    }

    /** Forgets all failures. */
    public void reset() {
        List.of(aiText, aiAudio, anki).forEach(CircuitBreaker::reset);
    }

    private static CircuitState state(CircuitBreaker breaker) {
        return switch (breaker.getState()) {
            case OPEN, FORCED_OPEN -> CircuitState.PAUSED;
            case HALF_OPEN -> CircuitState.TESTING;
            default -> CircuitState.OK;
        };
    }

    private static CircuitBreaker breaker(String name, ResilienceProperties properties, Duration pause,
                                          Predicate<Throwable> isFailure) {
        CircuitBreaker breaker = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(WINDOW)
                .minimumNumberOfCalls(properties.minimumCalls())
                .failureRateThreshold(60)
                .waitDurationInOpenState(pause)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(TEST_CALLS)
                // Other exceptions mean that the service answered, for example that a word was refused.
                .recordException(isFailure)
                .build());
        breaker.getEventPublisher().onStateTransition(event -> log.warn("Circuit {}: {} -> {}", name,
                event.getStateTransition().getFromState(), event.getStateTransition().getToState()));
        return breaker;
    }
}
