package com.ota.domain;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Runs one task per key at a time. Concurrent callers with the same key share the first caller's
 * outcome.
 *
 * <p>The first caller (Leader) runs the task on its own thread. Later callers (Followers) wait on
 * the Leader's future, bounded by a duration. The key is released before the outcome is
 * published, so a caller arriving afterwards starts a new flight. A failure of the task is
 * rethrown unchanged to the Leader and to every Follower.
 */
public final class SingleFlight<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> flights = new ConcurrentHashMap<>();

    /**
     * Runs {@code task} on the calling thread if no flight for {@code key} is running, otherwise
     * waits at most {@code wait} for the running flight.
     *
     * @throws FlightWaitTimeoutException if a Follower waited the bound without an outcome
     * @throws SearchInterruptedException if a Follower is interrupted; the interrupt flag is restored
     */
    public V run(K key, Duration wait, Supplier<V> task) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(wait, "wait");
        Objects.requireNonNull(task, "task");
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> running = flights.putIfAbsent(key, mine);
        return running == null ? lead(key, mine, task) : follow(key, running, wait);
    }

    private V lead(K key, CompletableFuture<V> flight, Supplier<V> task) {
        V value;
        try {
            value = task.get();
        } catch (Throwable failure) {
            flights.remove(key, flight);
            flight.completeExceptionally(failure);
            throw failure;
        }
        flights.remove(key, flight);
        flight.complete(value);
        return value;
    }

    private V follow(K key, CompletableFuture<V> flight, Duration wait) {
        try {
            return flight.get(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SearchInterruptedException("Interrupted while waiting for the search of " + key, e);
        } catch (TimeoutException e) {
            throw new FlightWaitTimeoutException("No outcome for " + key + " after " + wait);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        }
    }
}
