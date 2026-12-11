package com.ota.spike;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** {@code CompletableFuture} on a bounded pool of platform threads. */
final class CompletableFutureStrategy implements AggregationStrategy {

    private final ThreadPoolExecutor pool;
    private final AtomicInteger inFlight = new AtomicInteger();

    CompletableFutureStrategy(int poolSize) {
        this.pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(poolSize);
    }

    @Override
    public String name() {
        return "CompletableFuture, bounded platform pool (" + pool.getMaximumPoolSize() + ")";
    }

    @Override
    public int search(List<FlightProvider> providers, FlightSearch search, Duration timeout)
            throws InterruptedException {
        List<CompletableFuture<Integer>> calls = providers.stream()
                .map(provider -> CompletableFuture.supplyAsync(() -> call(provider, search), pool))
                .toList();
        long deadline = System.nanoTime() + timeout.toNanos();
        int answered = 0;
        for (CompletableFuture<Integer> call : calls) {
            try {
                answered += call.get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                // cancel() only completes the future. It does not interrupt the worker running the task.
                call.cancel(true);
            } catch (ExecutionException e) {
                // failed provider, dropped
            }
        }
        return answered;
    }

    private int call(FlightProvider provider, FlightSearch search) {
        inFlight.incrementAndGet();
        try {
            provider.search(search);
            return 1;
        } finally {
            inFlight.decrementAndGet();
        }
    }

    @Override
    public int callsInFlight() {
        return inFlight.get();
    }

    @Override
    public int busyPoolThreads() {
        return pool.getActiveCount();
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
