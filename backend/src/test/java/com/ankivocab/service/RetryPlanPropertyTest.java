package com.ankivocab.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Also with other settings, a pause is never too short, too long or endless. */
class RetryPlanPropertyTest {

    @Property
    void pausesStayInsideTheLimits(@ForAll @IntRange(min = 1, max = 600) int first,
                                   @ForAll @IntRange(min = 1, max = 100) int multiplier,
                                   @ForAll @IntRange(min = 600, max = 86_400) int longest,
                                   @ForAll @IntRange(min = 1, max = 50) int maxAttempts,
                                   @ForAll @IntRange(min = 1, max = 60) int failures) {
        RetryPlan plan = new RetryPlan(new RetryProperties(Duration.ofSeconds(first), multiplier,
                Duration.ofSeconds(longest), maxAttempts, Duration.ofSeconds(5)));

        assertThat(plan.pauseAfter(failures).isPresent()).isEqualTo(failures < maxAttempts);
        plan.pauseAfter(failures).ifPresent(pause -> assertThat(pause)
                .isBetween(Duration.ofSeconds(first), Duration.ofMillis(longest * 1200L)));
        assertThat(plan.pauseWhileAiIsPaused())
                .isBetween(Duration.ofSeconds(first), Duration.ofMillis(first * 1200L));
    }
}
