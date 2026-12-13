package com.ota.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Examples of the streaming engine ({@link SearchFlights#searchInto}, the in-memory limit) and of the
 * {@link CachedFlightSearch} miss path over fakes. The stale path and the Follower wait are covered by the
 * existing spec 015 tests, which still pass unchanged.
 *
 * <p><b>Validates: Requirements 5.4, 5.6, 5.8, 5.9, 5.10, 5.11, 10.1, 10.2, 10.5, 12.1, 12.2</b>
 */
class StreamingEngineExamplesTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final Markup MARKUP = new Markup(new BigDecimal("5"));
    private static final ItineraryValidator VALIDATOR = TestValidators.acceptAll();
    private static final Duration LONG = Duration.ofSeconds(5);

    private ExecutorService executor;

    @BeforeEach
    void start() {
        executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void stop() {
        executor.close();
    }

    @Test
    @DisplayName("each Provider intake is committed on success and discarded on failure, never both")
    void commitAndDiscardPerOutcome() {
        RecordingWriter writer = new RecordingWriter();
        SearchFlights engine = engine(LONG, Long.MAX_VALUE,
                streaming(ProviderId.ALPHA, 3, null),
                streaming(ProviderId.BETA, 2, new ProviderParsingException(ProviderId.BETA, "$.offers[2]", "bad payload", null)),
                streaming(ProviderId.GAMMA, 0, null));

        List<ProviderOutcome> outcomes = engine.searchInto(SEARCH, writer);

        assertThat(statuses(outcomes)).containsExactly(ProviderOutcome.Status.SUCCESS,
                ProviderOutcome.Status.FAILED, ProviderOutcome.Status.SUCCESS);
        assertThat(writer.events(ProviderId.ALPHA)).containsExactly("accept", "accept", "accept", "commit");
        assertThat(writer.events(ProviderId.BETA)).containsExactly("accept", "accept", "discard");
        assertThat(writer.events(ProviderId.GAMMA)).containsExactly("commit");
    }

    @Test
    @DisplayName("a Provider past the deadline after writing some offers is discarded and TIMED_OUT")
    void slowProviderIsDiscardedAndTimedOut() throws Exception {
        RecordingWriter writer = new RecordingWriter();
        FlightProvider slow = new FlightProvider() {
            @Override
            public ProviderId id() {
                return ProviderId.BETA;
            }

            @Override
            public List<ProviderOffer> search(FlightSearch search) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
                offers(ProviderId.BETA, 2).forEach(sink);
                try {
                    Thread.sleep(Duration.ofSeconds(30));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ProviderCommunicationException(ProviderId.BETA, java.util.OptionalInt.empty(),
                            "interrupted", e);
                }
            }
        };
        SearchFlights engine = engine(Duration.ofMillis(200), Long.MAX_VALUE,
                streaming(ProviderId.ALPHA, 2, null), slow);

        List<ProviderOutcome> outcomes = engine.searchInto(SEARCH, writer);

        assertThat(statuses(outcomes)).containsExactly(ProviderOutcome.Status.SUCCESS,
                ProviderOutcome.Status.TIMED_OUT);
        awaitEvents(writer, ProviderId.BETA, 3);
        assertThat(writer.events(ProviderId.BETA)).containsExactly("accept", "accept", "discard");
        assertThat(writer.events(ProviderId.ALPHA)).endsWith("commit");
    }

    @Test
    @DisplayName("a Provider that finishes writing after the deadline is never committed while reported TIMED_OUT")
    void providerFinishingAfterDeadlineDoesNotCommit() throws Exception {
        RecordingWriter writer = new RecordingWriter();
        FlightProvider late = new FlightProvider() {
            @Override
            public ProviderId id() {
                return ProviderId.ALPHA;
            }

            @Override
            public List<ProviderOffer> search(FlightSearch search) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
                offers(ProviderId.ALPHA, 1).forEach(sink);
                long end = System.nanoTime() + Duration.ofMillis(400).toNanos();
                // Busy wait that ignores sleep interruption, then returns normally: only the flag remains.
                while (System.nanoTime() < end) {
                    Thread.onSpinWait();
                }
            }
        };
        SearchFlights engine = engine(Duration.ofMillis(100), Long.MAX_VALUE, late);

        List<ProviderOutcome> outcomes = engine.searchInto(SEARCH, writer);

        assertThat(statuses(outcomes)).containsExactly(ProviderOutcome.Status.TIMED_OUT);
        awaitEvents(writer, ProviderId.ALPHA, 2);
        assertThat(writer.events(ProviderId.ALPHA)).containsExactly("accept", "discard");
    }

    @Test
    @DisplayName("the In_Memory_Limit passes at the limit and fails only the Provider that goes one over")
    void inMemoryLimitBoundary() {
        SearchFlights atLimit = engine(LONG, 5, streaming(ProviderId.ALPHA, 3, null),
                streaming(ProviderId.BETA, 2, null));
        AggregatedResult ok = atLimit.search(SEARCH);
        assertThat(statuses(ok.outcomes())).containsOnly(ProviderOutcome.Status.SUCCESS);
        assertThat(ok.itineraries()).hasSize(5);

        SearchFlights oneOver = engine(LONG, 5, streaming(ProviderId.ALPHA, 3, null),
                streaming(ProviderId.BETA, 3, null));
        AggregatedResult over = oneOver.search(SEARCH);
        long failed = over.outcomes().stream().filter(o -> o.status() == ProviderOutcome.Status.FAILED).count();
        long succeeded = over.outcomes().stream().filter(o -> o.status() == ProviderOutcome.Status.SUCCESS).count();
        assertThat(failed).as("only the Provider that crossed the limit fails").isEqualTo(1);
        assertThat(succeeded).isEqualTo(1);
        assertThat(over.itineraries()).hasSize(3);
    }

    @Test
    @DisplayName("a miss reads its first Page from the store and returns no live offers")
    void firstPageOfAMissComesFromReadPage() {
        CountingStore store = new CountingStore();
        SearchFlights engine = engine(LONG, Long.MAX_VALUE, streaming(ProviderId.ALPHA, 5, null));
        CachedFlightSearch cached = cached(engine, store);

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(store.readPages.get()).isEqualTo(1);
        assertThat(store.writer.completed).isTrue();
        assertThat(store.saves.get()).as("no in-memory save on the store path").isZero();
        assertThat(page.offers()).hasSize(3).isEqualTo(store.writer.sortedOffers().subList(0, 3));
    }

    @Test
    @DisplayName("a failure after the first Chunk aborts the set and answers PageUnavailableException")
    void failureAfterFirstChunkAborts() {
        CountingStore store = new CountingStore();
        FlightSearcher failing = new FlightSearcher() {
            @Override
            public AggregatedResult search(FlightSearch search) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ProviderOutcome> searchInto(FlightSearch search, ResultSetWriter writer) {
                StoredOfferIntake intake = writer.open(ProviderId.ALPHA);
                offers(ProviderId.ALPHA, 2).forEach(o -> intake.accept(PricedItinerary.of(o, MARKUP)));
                throw new IllegalStateException("chunk write failed");
            }
        };
        CachedFlightSearch cached = cached(failing, store);

        assertThatThrownBy(() -> cached.firstPage(SEARCH, OfferFilter.NONE))
                .isInstanceOf(PageUnavailableException.class);
        assertThat(store.writer.aborted).isTrue();
        assertThat(store.writer.completed).isFalse();
        assertThat(store.readPages.get()).isZero();
    }

    @Test
    @DisplayName("a begin failure falls back to the in-memory result and saves it")
    void beginFailureFallsBackToInMemory() {
        CountingStore store = new CountingStore();
        store.failBegin = true;
        SearchFlights engine = engine(LONG, Long.MAX_VALUE, streaming(ProviderId.ALPHA, 5, null));
        CachedFlightSearch cached = cached(engine, store);

        SearchPage page = cached.firstPage(SEARCH, OfferFilter.NONE);

        assertThat(page.offers()).hasSize(3);
        assertThat(store.writer).isNull();
        assertThat(store.saves.get()).isEqualTo(1);
        assertThat(store.readPages.get()).as("the live answer is not re-read").isZero();
    }

    private CachedFlightSearch cached(FlightSearcher searcher, ResultStore store) {
        return new CachedFlightSearch(searcher, store, new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30)),
                3, Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC));
    }

    private SearchFlights engine(Duration timeout, long limit, FlightProvider... providers) {
        return new SearchFlights(List.of(providers), executor, timeout, MARKUP, VALIDATOR, limit);
    }

    private static List<ProviderOutcome.Status> statuses(List<ProviderOutcome> outcomes) {
        return outcomes.stream().map(ProviderOutcome::status).toList();
    }

    /** The discard of a timed-out Provider runs on its own thread, so give it a moment. */
    private static void awaitEvents(RecordingWriter writer, ProviderId id, int count) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (writer.events(id).size() < count && System.nanoTime() < end) {
            Thread.sleep(10);
        }
    }

    /** Streams {@code count} offers, then fails with {@code failure} if given. */
    private static FlightProvider streaming(ProviderId id, int count, RuntimeException failure) {
        return new FlightProvider() {
            @Override
            public ProviderId id() {
                return id;
            }

            @Override
            public List<ProviderOffer> search(FlightSearch search) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
                offers(id, count).forEach(sink);
                if (failure != null) {
                    throw failure;
                }
            }
        };
    }

    private static List<ProviderOffer> offers(ProviderId id, int count) {
        return IntStream.range(0, count)
                .mapToObj(n -> new ProviderOffer(id, id + "-" + n, List.of(new FlightSegment(
                        "IB", "Iberia", "IB" + (100 + id.ordinal() * 10 + n), "BCN", "LHR",
                        Instant.parse("2030-01-15T08:00:00Z"), Instant.parse("2030-01-15T10:00:00Z"))),
                        new Money(BigDecimal.valueOf(100 + n + id.ordinal() * 50), "EUR")))
                .toList();
    }

    /** Writer that records the calls of each Provider intake in order. */
    private static final class RecordingWriter implements ResultSetWriter {
        private final Map<ProviderId, List<String>> events = new ConcurrentHashMap<>();
        private final List<PricedItinerary> committed = Collections.synchronizedList(new ArrayList<>());
        volatile boolean completed;
        volatile boolean aborted;

        List<String> events(ProviderId id) {
            return List.copyOf(events.getOrDefault(id, new CopyOnWriteArrayList<>()));
        }

        List<PricedItinerary> sortedOffers() {
            synchronized (committed) {
                return OfferOrder.firstOf(List.copyOf(committed), Integer.MAX_VALUE);
            }
        }

        @Override
        public StoredOfferIntake open(ProviderId provider) {
            List<String> log = events.computeIfAbsent(provider, p -> new CopyOnWriteArrayList<>());
            List<PricedItinerary> taken = new ArrayList<>();
            return new StoredOfferIntake() {
                @Override
                public void accept(PricedItinerary offer) {
                    log.add("accept");
                    taken.add(offer);
                }

                @Override
                public void commit() {
                    log.add("commit");
                    committed.addAll(taken);
                }

                @Override
                public void discard() {
                    log.add("discard");
                    taken.clear();
                }
            };
        }

        @Override
        public ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
            completed = true;
            return new ReadySetRef(UUID.randomUUID(), outcomes, committed.size(), expiresAt);
        }

        @Override
        public void abort() {
            aborted = true;
        }
    }

    /** Store whose writer is a {@link RecordingWriter}; counts page reads and in-memory saves. */
    private static final class CountingStore implements ResultStore {
        final AtomicInteger readPages = new AtomicInteger();
        final AtomicInteger saves = new AtomicInteger();
        RecordingWriter writer;
        boolean failBegin;

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.empty();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            readPages.incrementAndGet();
            List<PricedItinerary> sorted = writer.sortedOffers();
            return new StoredPage(sorted.stream().limit(limit).toList(), sorted.size() > limit);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, Instant now) {
            if (failBegin) {
                throw new IllegalStateException("begin failed");
            }
            writer = new RecordingWriter();
            return writer;
        }

        @Override
        public UUID save(ResultSet set) {
            saves.incrementAndGet();
            return UUID.randomUUID();
        }
    }
}
