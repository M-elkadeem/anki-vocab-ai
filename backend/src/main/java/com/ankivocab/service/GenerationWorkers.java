package com.ankivocab.service;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * A few background threads that work through the waiting cards. The queue is the database table itself, so
 * nothing is lost when the backend stops.
 */
@Component
@EnableConfigurationProperties(GenerationProperties.class)
public class GenerationWorkers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GenerationWorkers.class);
    private static final int SECONDS_TO_FINISH = 10;

    private final GenerationService generation;
    private final GenerationProperties properties;
    private ThreadPoolExecutor threads;
    private volatile boolean running;

    public GenerationWorkers(GenerationService generation, GenerationProperties properties) {
        this.generation = generation;
        this.properties = properties;
    }

    @Override
    public boolean isAutoStartup() {
        return properties.enabled();
    }

    /** An early phase: old cards are back in the queue before the web server accepts requests. */
    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public synchronized void start() {
        int recovered = generation.recoverUnfinishedCards();
        if (recovered > 0) {
            log.info("Continuing with {} cards that were unfinished when the backend stopped", recovered);
        }
        int workers = properties.workers();
        threads = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(workers),
                new CustomizableThreadFactory("card-worker-"), new ThreadPoolExecutor.DiscardPolicy());
        running = true;
        wakeUp();
    }

    /** Lets the workers finish their current card. What is still open is continued at the next start. */
    @Override
    public synchronized void stop() {
        running = false;
        threads.shutdown();
        try {
            if (!threads.awaitTermination(SECONDS_TO_FINISH, TimeUnit.SECONDS)) {
                log.warn("Stopping with unfinished cards. They are continued at the next start");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** After the commit, because before it the workers could not see the new cards. */
    @TransactionalEventListener
    void on(CardsWaiting event) {
        if (running) {
            wakeUp();
        }
    }

    /**
     * Called regularly. A card can be missed if another request locks its row for a moment just when the
     * workers look, because they pass over locked rows. Without this, it would wait until the next batch.
     */
    void lookForMissedCards() {
        if (running && generation.hasWaitingCards()) {
            wakeUp();
        }
    }

    /**
     * Discarding a task is safe here. It only happens when the queue is full, so another task has not
     * started yet, and that one will find the new cards.
     */
    private void wakeUp() {
        for (int i = 0; i < properties.workers(); i++) {
            threads.execute(this::work);
        }
    }

    private void work() {
        try {
            while (running && generation.processNext()) {
                // processNext does the work
            }
        } catch (RuntimeException e) {
            log.error("A worker stopped early, for example because the database is not reachable", e);
        }
    }
}
