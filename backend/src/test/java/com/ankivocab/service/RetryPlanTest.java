package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetryPlanTest {

    private final RetryPlan plan = new RetryPlan(new RetryProperties(
            Duration.ofSeconds(30), 4, Duration.ofHours(1), 6, Duration.ofSeconds(5)));

    @ParameterizedTest
    @CsvSource({"1, 30", "2, 120", "3, 480", "4, 1920", "5, 3600"})
    void pausesGetLongerUpToOneHour(int failures, long seconds) {
        for (int i = 0; i < 100; i++) {
            assertThat(plan.pauseAfter(failures).orElseThrow())
                    .isBetween(Duration.ofSeconds(seconds), Duration.ofSeconds(seconds * 12 / 10));
        }
    }

    @Test
    void veryShortPausesWorkToo() {
        RetryPlan fast = new RetryPlan(new RetryProperties(
                Duration.ofMillis(1), 1, Duration.ofMillis(1), 6, Duration.ofSeconds(5)));
        assertThat(fast.pauseWhileAiIsPaused()).isEqualTo(Duration.ofMillis(1));
    }

    @Test
    void givesUpAfterSixFailures() {
        assertThat(plan.pauseAfter(6)).isEmpty();
    }
}
