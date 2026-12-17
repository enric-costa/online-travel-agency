package com.ota.infrastructure.cache;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;

/**
 * Lets one caller at a time do the work for a key. The first caller for a key runs the task. Callers that
 * arrive for the same key while it runs wait for it, run nothing, and see how it ended: they return when it
 * finishes and they get the same exception if it fails. A caller that arrives after it has finished runs the
 * task again, so a failure is never remembered.
 *
 * <p>It works inside one process. With several backend instances each one has its own flight.
 * Waiters are not limited in time: they wait as long as the task runs, which here is bounded by the HTTP
 * timeouts of the providers.
 */
final class SingleFlight<K> {

    private final ConcurrentMap<K, CompletableFuture<Void>> flights = new ConcurrentHashMap<>();

    void run(K key, Runnable task) {
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> running = flights.putIfAbsent(key, mine);
        if (running != null) {
            await(running);
            return;
        }
        try {
            task.run();
            mine.complete(null);
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            flights.remove(key, mine);
        }
    }

    private static void await(CompletableFuture<Void> flight) {
        try {
            flight.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException failure) {
                throw failure;
            }
            if (cause instanceof Error failure) {
                throw failure;
            }
            throw new IllegalStateException(cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the same search to finish", e);
        }
    }
}
