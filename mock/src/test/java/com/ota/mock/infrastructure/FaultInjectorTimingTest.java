package com.ota.mock.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.ota.mock.domain.FaultDecision;
import com.ota.mock.domain.FaultPolicy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Timing tests with the real sleeper. Calls run concurrently so the suite stays fast. */
class FaultInjectorTimingTest {

    /** Allowance for scheduler jitter and thread start-up on a loaded machine. */
    private static final long TOLERANCE_MILLIS = 400;

    private static final Sleeper REAL_SLEEPER = Thread::sleep;

    private record Timed(FaultDecision decision, long elapsedMillis) {}

    @Test
    void eachCallTakesAtLeastTheDecidedDelayAndAtMostMaxPlusTolerance() throws Exception {
        FaultPolicy policy = new FaultPolicy(200, 800, BigDecimal.ZERO, 7);
        FaultInjector injector = new FaultInjector(policy, REAL_SLEEPER);

        List<Timed> results = runConcurrently(injector, 100);

        assertThat(results).hasSize(100).allSatisfy(t -> {
            assertThat(t.decision().delayMillis()).isBetween(200L, 800L);
            assertThat(t.elapsedMillis()).isGreaterThanOrEqualTo(t.decision().delayMillis());
            assertThat(t.elapsedMillis()).isLessThanOrEqualTo(800 + TOLERANCE_MILLIS);
        });
    }

    @Test
    void concurrentCallsWithFixedDelayCompleteInAboutOneDelayNotTheSum() throws Exception {
        int calls = 20;
        long delay = 300;
        FaultInjector injector = new FaultInjector(new FaultPolicy(delay, delay, BigDecimal.ZERO, 1), REAL_SLEEPER);

        long start = System.nanoTime();
        runConcurrently(injector, calls);
        long totalMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(totalMillis).isGreaterThanOrEqualTo(delay);
        assertThat(totalMillis).isLessThan(delay + TOLERANCE_MILLIS).isLessThan(calls * delay / 2);
    }

    @Test
    void writesDebugLineWithRequestNumberDelayAndOutcome() {
        Logger logger = (Logger) LoggerFactory.getLogger(FaultInjector.class);
        Level previous = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            FaultInjector injector = new FaultInjector(
                    new FaultPolicy(50, 50, new BigDecimal("100"), 3), REAL_SLEEPER);

            injector.next();

            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
                assertThat(event.getFormattedMessage()).isEqualTo("Request 1: delay 50 ms, outcome failure");
            });
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }
    }

    /** Starts all calls together and times each one individually. */
    private static List<Timed> runConcurrently(FaultInjector injector, int calls) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(calls);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Timed>> futures = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                futures.add(executor.submit(() -> {
                    go.await();
                    long start = System.nanoTime();
                    FaultDecision decision = injector.next();
                    return new Timed(decision, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }));
            }
            go.countDown();
            List<Timed> results = new ArrayList<>();
            for (Future<Timed> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }
}
