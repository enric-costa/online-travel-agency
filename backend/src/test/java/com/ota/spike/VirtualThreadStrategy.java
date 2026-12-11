package com.ota.spike;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** One virtual thread per provider call, cancelled with {@code Future.cancel(true)}. */
final class VirtualThreadStrategy implements AggregationStrategy {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger inFlight = new AtomicInteger();

    @Override
    public String name() {
        return "virtual thread per call";
    }

    @Override
    public int search(List<FlightProvider> providers, FlightSearch search, Duration timeout)
            throws InterruptedException {
        List<Future<Integer>> calls = providers.stream()
                .map(provider -> executor.submit(() -> call(provider, search)))
                .toList();
        long deadline = System.nanoTime() + timeout.toNanos();
        int answered = 0;
        for (Future<Integer> call : calls) {
            try {
                answered += call.get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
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
        return 0;
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
