package com.ota.infrastructure.provider;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.ota.domain.FlightProviderPort;
import com.ota.domain.FlightSearch;
import com.ota.domain.ProviderOffer;

/**
 * A {@link FlightProviderPort} made of other ports. It asks all of them at the same time, each on its own
 * virtual thread, waits for every one to finish and joins the offers of those that answered, in provider
 * order.
 *
 * <p>A provider that fails is logged and left out, so the result can be partial. If every provider fails
 * there is nothing to return, so the first failure is rethrown. There is no timeout: a provider that never
 * answers holds the search until its own HTTP timeout fires.
 */
public final class CompositeFlightProvider implements FlightProviderPort {

    private static final System.Logger LOG = System.getLogger(CompositeFlightProvider.class.getName());

    private final List<FlightProviderPort> providers;

    public CompositeFlightProvider(List<? extends FlightProviderPort> providers) {
        this.providers = List.copyOf(providers);
    }

    @Override
    public List<ProviderOffer> search(FlightSearch search) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<ProviderOffer>>> futures = providers.stream()
                    .map(provider -> executor.submit(() -> provider.search(search)))
                    .toList();
            return join(futures);
        }
    }

    private List<ProviderOffer> join(List<Future<List<ProviderOffer>>> futures) {
        List<ProviderOffer> offers = new ArrayList<>();
        List<Throwable> failures = new ArrayList<>();
        for (Future<List<ProviderOffer>> future : futures) {
            try {
                offers.addAll(future.get());
            } catch (ExecutionException e) {
                LOG.log(System.Logger.Level.WARNING, "A provider failed and is left out of the result", e.getCause());
                failures.add(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for the providers", e);
            }
        }
        if (failures.size() == futures.size()) {
            throw failures.getFirst() instanceof RuntimeException failure
                    ? failure
                    : new IllegalStateException("Every provider failed", failures.getFirst());
        }
        return List.copyOf(offers);
    }
}
