package com.ota.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SingleFlightTest {

    private static final Duration LONG_WAIT = Duration.ofSeconds(10);
    private static final long AWAIT_SECONDS = 10;

    private final SingleFlight<String, String> flight = new SingleFlight<>();
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    /** Starts a Leader that blocks until released and returns once it is running the task. */
    private Future<String> startLeader(String key, CountDownLatch release, AtomicInteger runs, Supplier<String> result)
            throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Future<String> leader = executor.submit(() -> flight.run(key, LONG_WAIT, () -> {
            runs.incrementAndGet();
            started.countDown();
            await(release);
            return result.get();
        }));
        assertTrue(started.await(AWAIT_SECONDS, TimeUnit.SECONDS));
        return leader;
    }

    private interface Supplier<T> extends java.util.function.Supplier<T> {}

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(AWAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Waits until the given number of Followers is blocked inside the flight. */
    private static void awaitWaiting(List<Thread> threads) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AWAIT_SECONDS);
        while (threads.stream().anyMatch(t -> t.getState() != Thread.State.TIMED_WAITING)) {
            assertTrue(System.nanoTime() < deadline, "followers did not start waiting");
            Thread.sleep(5);
        }
    }

    private List<Future<String>> startFollowers(String key, int count, List<Thread> threads, Duration wait) {
        List<Future<String>> followers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            CompletableFuture<Thread> self = new CompletableFuture<>();
            followers.add(executor.submit(() -> {
                self.complete(Thread.currentThread());
                return flight.run(key, wait, () -> {
                    throw new AssertionError("a Follower must not run the task");
                });
            }));
            threads.add(self.join());
        }
        return followers;
    }

    @Test
    void severalCallersShareOneExecution() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        Future<String> leader = startLeader("k", release, runs, () -> "value");
        List<Thread> threads = new ArrayList<>();
        List<Future<String>> followers = startFollowers("k", 5, threads, LONG_WAIT);
        awaitWaiting(threads);

        release.countDown();

        assertEquals("value", leader.get(AWAIT_SECONDS, TimeUnit.SECONDS));
        for (Future<String> follower : followers) {
            assertEquals("value", follower.get(AWAIT_SECONDS, TimeUnit.SECONDS));
        }
        assertEquals(1, runs.get());
    }

    @Test
    void keyIsReleasedAfterSuccess() {
        AtomicInteger runs = new AtomicInteger();

        flight.run("k", LONG_WAIT, () -> "a" + runs.incrementAndGet());
        String second = flight.run("k", LONG_WAIT, () -> "a" + runs.incrementAndGet());

        assertEquals("a2", second);
        assertEquals(2, runs.get());
    }

    @Test
    void keyIsReleasedAfterFailure() {
        assertThrows(IllegalStateException.class, () -> flight.run("k", LONG_WAIT, () -> {
            throw new IllegalStateException("boom");
        }));

        assertEquals("ok", flight.run("k", LONG_WAIT, () -> "ok"));
    }

    @Test
    void failureIsSharedByLeaderAndFollowersUnchanged() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("boom");
        Future<String> leader = startLeader("k", release, runs, () -> {
            throw failure;
        });
        List<Thread> threads = new ArrayList<>();
        List<Future<String>> followers = startFollowers("k", 3, threads, LONG_WAIT);
        awaitWaiting(threads);

        release.countDown();

        assertSame(failure, assertThrows(java.util.concurrent.ExecutionException.class,
                () -> leader.get(AWAIT_SECONDS, TimeUnit.SECONDS)).getCause());
        for (Future<String> follower : followers) {
            assertSame(failure, assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> follower.get(AWAIT_SECONDS, TimeUnit.SECONDS)).getCause());
        }
        assertEquals(1, runs.get());
    }

    @Test
    void followerTimesOutWhileLeaderKeepsRunning() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        Future<String> leader = startLeader("k", release, runs, () -> "value");

        assertThrows(FlightWaitTimeoutException.class,
                () -> flight.run("k", Duration.ofMillis(50), () -> "never"));

        assertFalse(leader.isDone());
        release.countDown();
        assertEquals("value", leader.get(AWAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, runs.get());
    }

    @Test
    void followerInterruptRestoresFlagAndLeavesFlightRunning() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        Future<String> leader = startLeader("k", release, runs, () -> "value");
        AtomicBoolean flagRestored = new AtomicBoolean();
        AtomicBoolean interruptedFailure = new AtomicBoolean();
        CompletableFuture<Thread> self = new CompletableFuture<>();
        Thread follower = new Thread(() -> {
            self.complete(Thread.currentThread());
            try {
                flight.run("k", LONG_WAIT, () -> "never");
            } catch (SearchInterruptedException e) {
                interruptedFailure.set(true);
                flagRestored.set(Thread.currentThread().isInterrupted());
            }
        });
        follower.start();
        awaitWaiting(List.of(self.join()));

        follower.interrupt();
        follower.join(TimeUnit.SECONDS.toMillis(AWAIT_SECONDS));

        assertTrue(interruptedFailure.get());
        assertTrue(flagRestored.get());
        assertFalse(leader.isDone());
        release.countDown();
        assertEquals("value", leader.get(AWAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, runs.get());
    }

    @Test
    void differentKeysRunInParallel() throws Exception {
        CountDownLatch bothRunning = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        List<Future<String>> results = new ArrayList<>();
        for (String key : List.of("a", "b")) {
            results.add(executor.submit(() -> flight.run(key, LONG_WAIT, () -> {
                runs.incrementAndGet();
                bothRunning.countDown();
                await(release);
                return key;
            })));
        }

        assertTrue(bothRunning.await(AWAIT_SECONDS, TimeUnit.SECONDS), "both keys must run at the same time");
        release.countDown();

        assertEquals("a", results.get(0).get(AWAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals("b", results.get(1).get(AWAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(2, runs.get());
    }
}
