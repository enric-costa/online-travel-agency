package com.ota.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Queries every {@link FlightProvider} at the same time and waits at most one shared deadline
 * ({@code start + providerTimeout}). A provider that fails, throws unexpectedly or is too slow is
 * left out of the result, logged, and reported through its {@link ProviderOutcome}. The search
 * itself never fails because of a provider.
 *
 * <p>The executor is injected and owned by the caller, which closes it. Calls that pass the
 * deadline are cancelled with an interrupt so their threads are released.
 */
public final class SearchFlights implements FlightSearcher {

    private static final System.Logger LOG = System.getLogger(SearchFlights.class.getName());

    private final List<FlightProvider> providers;
    private final ExecutorService executor;
    private final Duration providerTimeout;
    private final Markup markup;
    private final ItineraryValidator validator;

    public SearchFlights(List<FlightProvider> providers, ExecutorService executor, Duration providerTimeout,
                         Markup markup, ItineraryValidator validator) {
        if (providers == null || providers.isEmpty() || providers.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("providers must not be empty or contain null");
        }
        Set<ProviderId> seen = EnumSet.noneOf(ProviderId.class);
        providers.forEach(provider -> {
            if (!seen.add(provider.id())) {
                throw new IllegalArgumentException("duplicate provider " + provider.id());
            }
        });
        if (executor == null) {
            throw new IllegalArgumentException("executor must not be null");
        }
        if (providerTimeout == null || providerTimeout.isZero() || providerTimeout.isNegative()) {
            throw new IllegalArgumentException("providerTimeout must be positive but was " + providerTimeout);
        }
        if (markup == null) {
            throw new IllegalArgumentException("markup must not be null");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }
        this.providers = List.copyOf(providers);
        this.executor = executor;
        this.providerTimeout = providerTimeout;
        this.markup = markup;
        this.validator = validator;
    }

    /**
     * @return the cheapest offer per itinerary of the providers that answered, priced with the
     *         markup, and one outcome
     *         per configured provider
     * @throws SearchInterruptedException if the calling thread is interrupted while waiting
     */
    @Override
    public AggregatedResult search(FlightSearch search) {
        long start = System.nanoTime();
        long deadline = start + providerTimeout.toNanos();

        List<Future<Attempt>> futures = providers.stream()
                .map(provider -> executor.submit(call(provider, search)))
                .toList();

        List<ProviderOffer> offers = new ArrayList<>();
        List<ProviderOutcome> outcomes = new ArrayList<>();
        for (int i = 0; i < providers.size(); i++) {
            ProviderId id = providers.get(i).id();
            try {
                Attempt attempt = futures.get(i).get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
                if (attempt.failure() == null) {
                    offers.addAll(attempt.offers());
                    outcomes.add(new ProviderOutcome(id, ProviderOutcome.Status.SUCCESS, attempt.elapsed()));
                } else {
                    outcomes.add(failed(id, attempt.elapsed(), attempt.failure()));
                }
            } catch (TimeoutException e) {
                futures.get(i).cancel(true);
                outcomes.add(timedOut(id, Duration.ofNanos(Math.max(deadline - start, 0)), e));
            } catch (ExecutionException e) {
                outcomes.add(failed(id, sinceNanos(start), e.getCause()));
            } catch (InterruptedException e) {
                futures.forEach(future -> future.cancel(true));
                Thread.currentThread().interrupt();
                throw new SearchInterruptedException("search interrupted while waiting for providers", e);
            } catch (RuntimeException e) {
                outcomes.add(failed(id, sinceNanos(start), e));
            }
        }
        List<ProviderOffer> valid = new ArrayList<>();
        Map<RuleName, Long> rejectedPerRule = new EnumMap<>(RuleName.class);
        long rejected = 0;
        for (ProviderOffer offer : offers) {
            List<RuleName> violations = validator.violations(offer);
            if (violations.isEmpty()) {
                valid.add(offer);
            } else {
                rejected++;
                violations.forEach(rule -> rejectedPerRule.merge(rule, 1L, Long::sum));
            }
        }
        List<PricedItinerary> itineraries = CheapestOffers.select(valid).stream()
                .map(offer -> PricedItinerary.of(offer, markup))
                .toList();
        LOG.log(System.Logger.Level.DEBUG, "Search %s: received %d offers, rejected %d invalid %s, dropped %d duplicates"
                .formatted(search, offers.size(), rejected, rejectedPerRule, valid.size() - itineraries.size()));
        return new AggregatedResult(itineraries, outcomes);
    }

    private static Callable<Attempt> call(FlightProvider provider, FlightSearch search) {
        return () -> {
            long begin = System.nanoTime();
            try {
                return new Attempt(provider.search(search), sinceNanos(begin), null);
            } catch (RuntimeException e) {
                return new Attempt(List.of(), sinceNanos(begin), e);
            }
        };
    }

    private static Duration sinceNanos(long start) {
        return Duration.ofNanos(Math.max(System.nanoTime() - start, 0));
    }

    private static ProviderOutcome failed(ProviderId id, Duration elapsed, Throwable cause) {
        LOG.log(System.Logger.Level.WARNING,
                "Provider %s FAILED after %d ms".formatted(id, elapsed.toMillis()), cause);
        return new ProviderOutcome(id, ProviderOutcome.Status.FAILED, elapsed);
    }

    private static ProviderOutcome timedOut(ProviderId id, Duration elapsed, Throwable cause) {
        LOG.log(System.Logger.Level.WARNING,
                "Provider %s TIMED_OUT after %d ms".formatted(id, elapsed.toMillis()), cause);
        return new ProviderOutcome(id, ProviderOutcome.Status.TIMED_OUT, elapsed);
    }

    /** Result of one provider call, measured inside the call; {@code failure} is null on success. */
    private record Attempt(List<ProviderOffer> offers, Duration elapsed, RuntimeException failure) { }
}
