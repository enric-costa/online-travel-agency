package com.ota.domain;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only, thread-safe {@link FlightProvider} with a scripted behaviour.
 *
 * <p>Behaviours: return offers after a delay, throw a given exception, or block until interrupted.
 * It records how many times it was invoked and the {@link FlightSearch} of each invocation.
 */
public final class FakeFlightProvider implements FlightProvider {

    @FunctionalInterface
    private interface Behaviour {
        List<ProviderOffer> run(FlightSearch search) throws InterruptedException;
    }

    private final ProviderId id;
    private final Behaviour behaviour;
    private final AtomicInteger invocations = new AtomicInteger();
    private final List<FlightSearch> receivedSearches = new CopyOnWriteArrayList<>();
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch interrupted = new CountDownLatch(1);

    private FakeFlightProvider(ProviderId id, Behaviour behaviour) {
        this.id = id;
        this.behaviour = behaviour;
    }

    /** Returns the offers immediately. */
    public static FakeFlightProvider returning(ProviderId id, List<ProviderOffer> offers) {
        return returningAfter(id, Duration.ZERO, offers);
    }

    /** Returns the offers after sleeping for the delay. */
    public static FakeFlightProvider returningAfter(ProviderId id, Duration delay, List<ProviderOffer> offers) {
        List<ProviderOffer> copy = List.copyOf(offers);
        return new FakeFlightProvider(id, search -> {
            sleep(delay);
            return copy;
        });
    }

    /** Returns offers computed from the search, after the delay. */
    public static FakeFlightProvider answering(
            ProviderId id, Duration delay, java.util.function.Function<FlightSearch, List<ProviderOffer>> answer) {
        return new FakeFlightProvider(id, search -> {
            sleep(delay);
            return answer.apply(search);
        });
    }

    /** Throws the given exception immediately. */
    public static FakeFlightProvider throwing(ProviderId id, RuntimeException failure) {
        return new FakeFlightProvider(id, search -> {
            throw failure;
        });
    }

    /** Blocks until the calling thread is interrupted, then restores the flag and fails. */
    public static FakeFlightProvider blockingUntilInterrupted(ProviderId id) {
        var holder = new FakeFlightProvider[1];
        holder[0] = new FakeFlightProvider(id, search -> {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                holder[0].interrupted.countDown();
                throw e;
            }
            return List.of();
        });
        return holder[0];
    }

    @Override
    public ProviderId id() {
        return id;
    }

    @Override
    public List<ProviderOffer> search(FlightSearch search) {
        invocations.incrementAndGet();
        receivedSearches.add(search);
        started.countDown();
        try {
            return behaviour.run(search);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderCommunicationException(
                    id, java.util.OptionalInt.empty(), "Interrupted " + id, e);
        }
    }

    public int invocationCount() {
        return invocations.get();
    }

    /** Snapshot of the searches received, in invocation order. */
    public List<FlightSearch> receivedSearches() {
        return List.copyOf(receivedSearches);
    }

    public boolean awaitStarted(Duration timeout) throws InterruptedException {
        return started.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    /** Whether a blocked call observed its interruption within the timeout. */
    public boolean awaitInterrupted(Duration timeout) throws InterruptedException {
        return interrupted.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    private static void sleep(Duration delay) throws InterruptedException {
        if (!delay.isZero()) {
            Thread.sleep(delay);
        }
    }
}
