package com.ankivocab.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Work that starts by itself at fixed times. */
@Configuration
@EnableScheduling
@ConditionalOnProperty("app.generation.enabled")
public class Housekeeping {

    private static final Logger log = LoggerFactory.getLogger(Housekeeping.class);

    private final GenerationService generation;
    private final GenerationWorkers workers;
    private final IdempotentRequests requests;

    public Housekeeping(GenerationService generation, GenerationWorkers workers, IdempotentRequests requests) {
        this.generation = generation;
        this.workers = workers;
        this.requests = requests;
    }

    @Scheduled(fixedDelayString = "${app.retry.check-every}")
    void retryFailedCards() {
        int cards = generation.retryDueCards();
        if (cards > 0) {
            log.info("Trying {} failed cards again", cards);
        }
        workers.lookForMissedCards();
    }

    @Scheduled(fixedDelayString = "PT1H")
    void forgetOldRequests() {
        requests.deleteOld();
    }
}
