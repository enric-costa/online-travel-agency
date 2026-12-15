package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Example tests for timing, timeout, logging, interruption, load and constructor validation.
 *
 * <p><b>Validates: Requirements 1.2, 1.3, 2.6, 3.4, 3.6, 3.7, 3.9, 4.2, 4.3, 4.4, 7.1, 7.2</b>
 */
class SearchFlightsTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final Duration LONG_TIMEOUT = Duration.ofSeconds(5);

    private static final Markup MARKUP = new Markup(new BigDecimal("5"));
    private static final ItineraryValidator VALIDATOR = TestValidators.acceptAll();

    private ExecutorService executor;

    @BeforeEach
    void startExecutor() {
        executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void stopExecutor() {
        executor.close();
    }

    @Test
    @DisplayName("all provider calls start before any of them is released")
    void allCallsStartBeforeAnyIsReleased() throws Exception {
        CountDownLatch allStarted = new CountDownLatch(ProviderId.values().length);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean releasedBeforeAllStarted = new AtomicBoolean();
        List<FlightProvider> providers = java.util.Arrays.stream(ProviderId.values())
                .<FlightProvider>map(id -> new FlightProvider() {
                    @Override
                    public ProviderId id() {
                        return id;
                    }

                    @Override
                    public List<ProviderOffer> search(FlightSearch search) {
                        allStarted.countDown();
                        try {
                            // Only the main thread releases, after seeing every call started.
                            if (!release.await(LONG_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                                releasedBeforeAllStarted.set(true);
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return offers(id, 1);
                    }
                })
                .toList();
        SearchFlights searchFlights = new SearchFlights(providers, executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge());

        Future<AggregatedResult> result = Executors.newSingleThreadExecutor().submit(() -> searchFlights.search(SEARCH));
        assertThat(allStarted.await(2, TimeUnit.SECONDS))
                .as("every provider call started while none was released").isTrue();
        release.countDown();

        assertThat(result.get(2, TimeUnit.SECONDS).outcomes())
                .allMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        assertThat(releasedBeforeAllStarted).isFalse();
    }

    @Test
    @DisplayName("three delayed providers finish near one delay, not three")
    void delayedProvidersFinishNearOneDelay() {
        Duration delay = Duration.ofMillis(300);
        SearchFlights searchFlights = new SearchFlights(delayedProviders(delay), executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge());

        long start = System.nanoTime();
        AggregatedResult result = searchFlights.search(SEARCH);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result.itineraries()).hasSize(3);
        assertThat(elapsed).isGreaterThanOrEqualTo(delay).isLessThan(delay.multipliedBy(2));
    }

    @Test
    @DisplayName("a blocked provider is interrupted and the search returns near the timeout with the other offers")
    void blockedProviderIsInterruptedAtTimeout() throws Exception {
        Duration timeout = Duration.ofMillis(300);
        FakeFlightProvider blocked = FakeFlightProvider.blockingUntilInterrupted(ProviderId.BETA);
        List<ProviderOffer> alpha = offers(ProviderId.ALPHA, 2);
        List<ProviderOffer> gamma = offers(ProviderId.GAMMA, 1);
        SearchFlights searchFlights = new SearchFlights(List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA, alpha),
                blocked,
                FakeFlightProvider.returning(ProviderId.GAMMA, gamma)), executor, timeout, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge());

        long start = System.nanoTime();
        AggregatedResult result = searchFlights.search(SEARCH);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isGreaterThanOrEqualTo(timeout).isLessThan(timeout.plusMillis(500));
        assertThat(result.itineraries().stream().map(PricedItinerary::offer).toList())
                .containsExactlyElementsOf(concat(alpha, gamma));
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsExactly(
                ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.TIMED_OUT, ProviderOutcome.Status.SUCCESS);
        assertThat(blocked.awaitInterrupted(Duration.ofSeconds(2))).as("blocked call was interrupted").isTrue();
    }

    @Test
    @DisplayName("a failure is logged with provider id, outcome, elapsed time and cause, and the result holds no cause")
    void failureIsLoggedWithCauseAndResultHasNone() {
        ProviderCommunicationException cause = new ProviderCommunicationException(
                ProviderId.BETA, OptionalInt.of(503), "unavailable", null);
        List<FlightProvider> providers = List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA, offers(ProviderId.ALPHA, 1)),
                FakeFlightProvider.throwing(ProviderId.BETA, cause),
                FakeFlightProvider.returningAfter(ProviderId.GAMMA, Duration.ofSeconds(2), offers(ProviderId.GAMMA, 1)));

        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getLogger(SearchFlights.class.getName());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previous = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        AggregatedResult result;
        try {
            result = new SearchFlights(providers, executor, Duration.ofMillis(200), TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()).search(SEARCH);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }

        // The search also logs a DEBUG summary of dropped duplicates, so only warnings count here.
        List<LogRecord> warnings = records.stream()
                .filter(r -> r.getLevel().intValue() >= Level.WARNING.intValue())
                .toList();
        assertThat(warnings).hasSize(2);
        LogRecord failed = warnings.stream().filter(r -> r.getMessage().contains("BETA")).findFirst().orElseThrow();
        assertThat(failed.getMessage()).contains("FAILED").containsPattern("\\d+ ms");
        assertThat(failed.getThrown()).isSameAs(cause);
        LogRecord timedOut = warnings.stream().filter(r -> r.getMessage().contains("GAMMA")).findFirst().orElseThrow();
        assertThat(timedOut.getMessage()).contains("TIMED_OUT").containsPattern("\\d+ ms");
        assertThat(timedOut.getThrown()).isNotNull();

        // The result exposes statuses and elapsed time only: no exception, no message.
        assertThat(java.util.Arrays.stream(ProviderOutcome.class.getRecordComponents())
                .map(c -> c.getType().getSimpleName()).toList())
                .containsExactly("ProviderId", "Status", "Duration");
        assertThat(result.outcomes().stream().map(ProviderOutcome::status).toList()).containsExactly(
                ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.FAILED, ProviderOutcome.Status.TIMED_OUT);
    }

    @Test
    @DisplayName("an interrupted caller cancels the calls, keeps the interrupt flag and gets SearchInterruptedException")
    void interruptedCallerCancelsCalls() throws Exception {
        FakeFlightProvider first = FakeFlightProvider.blockingUntilInterrupted(ProviderId.ALPHA);
        FakeFlightProvider second = FakeFlightProvider.blockingUntilInterrupted(ProviderId.BETA);
        SearchFlights searchFlights = new SearchFlights(
                List.of(first, second, FakeFlightProvider.blockingUntilInterrupted(ProviderId.GAMMA)),
                executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge());
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicBoolean flagKept = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            try {
                searchFlights.search(SEARCH);
            } catch (Throwable t) {
                thrown.set(t);
                flagKept.set(Thread.currentThread().isInterrupted());
            }
        });

        caller.start();
        assertThat(first.awaitStarted(Duration.ofSeconds(2))).isTrue();
        assertThat(second.awaitStarted(Duration.ofSeconds(2))).isTrue();
        caller.interrupt();
        caller.join(2_000);

        assertThat(caller.isAlive()).isFalse();
        assertThat(thrown.get()).isInstanceOf(SearchInterruptedException.class);
        assertThat(flagKept).as("interrupt flag kept").isTrue();
        assertThat(first.awaitInterrupted(Duration.ofSeconds(2))).as("first call cancelled").isTrue();
        assertThat(second.awaitInterrupted(Duration.ofSeconds(2))).as("second call cancelled").isTrue();
    }

    @Test
    @DisplayName("100 concurrent searches with 200 ms providers complete without errors in bounded time")
    void hundredConcurrentSearchesComplete() throws Exception {
        Duration delay = Duration.ofMillis(200);
        SearchFlights searchFlights = new SearchFlights(delayedProviders(delay), executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge());

        long start = System.nanoTime();
        List<AggregatedResult> results;
        try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<AggregatedResult>> futures = IntStream.range(0, 100)
                    .mapToObj(i -> callers.submit(() -> searchFlights.search(SEARCH)))
                    .toList();
            results = new ArrayList<>();
            for (Future<AggregatedResult> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(results).hasSize(100).allSatisfy(r -> {
            assertThat(r.itineraries()).hasSize(3);
            assertThat(r.outcomes()).allMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        });
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("every provider answering with no offers returns an empty result with SUCCESS outcomes")
    void everyProviderEmptyReturnsEmptyResult() {
        List<FlightProvider> providers = java.util.Arrays.stream(ProviderId.values())
                .<FlightProvider>map(id -> FakeFlightProvider.returning(id, List.of()))
                .toList();

        AggregatedResult result = new SearchFlights(providers, executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()).search(SEARCH);

        assertThat(result.itineraries()).isEmpty();
        assertThat(result.outcomes()).hasSize(3).allMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
    }

    @Test
    @DisplayName("constructor rejects an empty provider list")
    void rejectsEmptyProviders() {
        assertThatThrownBy(() -> new SearchFlights(List.of(), executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("constructor rejects duplicate provider ids")
    void rejectsDuplicateProviders() {
        List<FlightProvider> providers = List.of(
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of()),
                FakeFlightProvider.returning(ProviderId.ALPHA, List.of()));
        assertThatThrownBy(() -> new SearchFlights(providers, executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ALPHA");
    }

    @Test
    @DisplayName("constructor rejects a zero or negative timeout")
    void rejectsNonPositiveTimeout() {
        List<FlightProvider> providers = List.of(FakeFlightProvider.returning(ProviderId.ALPHA, List.of()));
        assertThatThrownBy(() -> new SearchFlights(providers, executor, Duration.ZERO, TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SearchFlights(providers, executor, Duration.ofMillis(-1), TestPolicies.markup(MARKUP), VALIDATOR, TestPolicies.noSurcharge()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("constructor rejects a null validator")
    void rejectsNullValidator() {
        List<FlightProvider> providers = List.of(FakeFlightProvider.returning(ProviderId.ALPHA, List.of()));
        assertThatThrownBy(() -> new SearchFlights(providers, executor, LONG_TIMEOUT, TestPolicies.markup(MARKUP), null, TestPolicies.noSurcharge()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("validator");
    }

    private static List<FlightProvider> delayedProviders(Duration delay) {
        return java.util.Arrays.stream(ProviderId.values())
                .<FlightProvider>map(id -> FakeFlightProvider.returningAfter(id, delay, offers(id, 1)))
                .toList();
    }

    private static List<ProviderOffer> concat(List<ProviderOffer> first, List<ProviderOffer> second) {
        List<ProviderOffer> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static List<ProviderOffer> offers(ProviderId id, int count) {
        return IntStream.range(0, count)
                .mapToObj(n -> new ProviderOffer(id, id + "-" + n, List.of(new FlightSegment(
                        "IB", "Iberia", "IB" + (100 + id.ordinal() * 10 + n), "BCN", "LHR",
                        Instant.parse("2030-01-15T08:00:00Z"), Instant.parse("2030-01-15T10:00:00Z"))),
                        new Money(BigDecimal.valueOf(100 + n), "EUR")))
                .toList();
    }
}
