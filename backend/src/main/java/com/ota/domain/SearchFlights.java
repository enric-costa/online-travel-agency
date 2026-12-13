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
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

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

    /** Default for {@code search.max-in-memory-offers}. */
    public static final long DEFAULT_MAX_IN_MEMORY_OFFERS = 500_000;

    private final List<FlightProvider> providers;
    private final ExecutorService executor;
    private final Duration providerTimeout;
    private final Markup markup;
    private final ItineraryValidator validator;
    private final long maxInMemoryOffers;

    public SearchFlights(List<FlightProvider> providers, ExecutorService executor, Duration providerTimeout,
                         Markup markup, ItineraryValidator validator) {
        this(providers, executor, providerTimeout, markup, validator, DEFAULT_MAX_IN_MEMORY_OFFERS);
    }

    public SearchFlights(List<FlightProvider> providers, ExecutorService executor, Duration providerTimeout,
                         Markup markup, ItineraryValidator validator, long maxInMemoryOffers) {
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
        if (maxInMemoryOffers < 1) {
            throw new IllegalArgumentException("maxInMemoryOffers must be positive but was " + maxInMemoryOffers);
        }
        this.maxInMemoryOffers = maxInMemoryOffers;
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
        AtomicLong shared = new AtomicLong();
        List<InMemoryOfferIntake> intakes = providers.stream()
                .map(provider -> new InMemoryOfferIntake(shared, maxInMemoryOffers))
                .toList();
        Run run = run(search, List.copyOf(intakes));
        List<ProviderOutcome> outcomes = run.outcomes();
        List<ProviderOffer> valid = new ArrayList<>();
        for (int i = 0; i < intakes.size(); i++) {
            if (outcomes.get(i).status() == ProviderOutcome.Status.SUCCESS) {
                valid.addAll(intakes.get(i).offers());
            }
        }
        List<PricedItinerary> itineraries = CheapestOffers.select(valid).stream()
                .map(offer -> PricedItinerary.of(offer, markup))
                .toList();
        LOG.log(System.Logger.Level.DEBUG, "Search %s: received %d offers, rejected %d invalid %s, dropped %d duplicates"
                .formatted(search, run.stats().received, run.stats().rejected, run.stats().rejectedPerRule,
                        valid.size() - itineraries.size()));
        return new AggregatedResult(itineraries, outcomes);
    }

    /**
     * Runs the same engine as {@link #search} but sends each validated offer, priced with the markup,
     * to the writer: one {@link StoredOfferIntake} per provider. Does not call
     * {@link ResultSetWriter#complete} or {@link ResultSetWriter#abort}; the caller owns that.
     *
     * @return one outcome per configured provider
     * @throws SearchInterruptedException if the calling thread is interrupted while waiting
     */
    @Override
    public List<ProviderOutcome> searchInto(FlightSearch search, ResultSetWriter writer) {
        if (writer == null) {
            throw new IllegalArgumentException("writer must not be null");
        }
        List<OfferIntake> intakes = providers.stream()
                .map(provider -> pricing(writer.open(provider.id())))
                .toList();
        Run run = run(search, intakes);
        LOG.log(System.Logger.Level.DEBUG, "Search %s: received %d offers, rejected %d invalid %s"
                .formatted(search, run.stats().received, run.stats().rejected, run.stats().rejectedPerRule));
        return run.outcomes();
    }

    private OfferIntake pricing(StoredOfferIntake stored) {
        return new OfferIntake() {
            @Override
            public void accept(ProviderOffer offer) {
                stored.accept(PricedItinerary.of(offer, markup));
            }

            @Override
            public void commit() {
                stored.commit();
            }

            @Override
            public void discard() {
                stored.discard();
            }
        };
    }

    /** Calls every provider on the executor under the shared deadline and returns one outcome each, in provider order. */
    private Run run(FlightSearch search, List<? extends OfferIntake> intakes) {
        long start = System.nanoTime();
        long deadline = start + providerTimeout.toNanos();

        List<Future<Attempt>> futures = IntStream.range(0, providers.size())
                .mapToObj(i -> executor.submit(call(providers.get(i), search, intakes.get(i))))
                .toList();

        List<ProviderOutcome> outcomes = new ArrayList<>();
        Stats total = new Stats();
        for (int i = 0; i < providers.size(); i++) {
            ProviderId id = providers.get(i).id();
            try {
                Attempt attempt = futures.get(i).get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
                total.add(attempt.stats());
                if (attempt.failure() == null) {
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
        return new Run(outcomes, total);
    }

    /**
     * One provider call: streams its offers through validation into the intake, then commits. Anything
     * that stops it before the commit completes, including the deadline interrupt, discards the intake.
     * The elapsed time includes the commit.
     */
    private Callable<Attempt> call(FlightProvider provider, FlightSearch search, OfferIntake intake) {
        return () -> {
            long begin = System.nanoTime();
            Stats stats = new Stats();
            boolean committed = false;
            try {
                provider.stream(search, offer -> {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new SearchInterruptedException("provider call cancelled", null);
                    }
                    stats.received++;
                    List<RuleName> violations = validator.violations(offer);
                    if (violations.isEmpty()) {
                        intake.accept(offer);
                    } else {
                        stats.rejected++;
                        violations.forEach(rule -> stats.rejectedPerRule.merge(rule, 1L, Long::sum));
                    }
                });
                if (Thread.currentThread().isInterrupted()) {
                    throw new SearchInterruptedException("provider call cancelled", null);
                }
                intake.commit();
                committed = true;
                return new Attempt(sinceNanos(begin), null, stats);
            } catch (RuntimeException e) {
                return new Attempt(sinceNanos(begin), e, stats);
            } finally {
                if (!committed) {
                    discardQuietly(intake, provider.id());
                }
            }
        };
    }

    private static void discardQuietly(OfferIntake intake, ProviderId id) {
        try {
            intake.discard();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Discarding the offers of provider %s failed".formatted(id), e);
        }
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
    private record Attempt(Duration elapsed, RuntimeException failure, Stats stats) { }

    private record Run(List<ProviderOutcome> outcomes, Stats stats) { }

    /** Counters of one provider call, written by that call's thread only and read after it finished. */
    private static final class Stats {
        long received;
        long rejected;
        final Map<RuleName, Long> rejectedPerRule = new EnumMap<>(RuleName.class);

        void add(Stats other) {
            received += other.received;
            rejected += other.rejected;
            other.rejectedPerRule.forEach((rule, count) -> rejectedPerRule.merge(rule, count, Long::sum));
        }
    }
}
