package com.ota.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CachedFlightSearchStalePropertyTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final String[] CARRIERS = {"IB", "VY", "AF", "LH"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 150);
    }

    /**
     * <b>Validates: Requirements 4.1, 4.4, 4.5, 4.9, 6.2</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 6: Stale only on total failure")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 6: Stale only on total failure "
            + "[seed={0}]")
    @MethodSource("seeds")
    void staleOnlyOnTotalFailure(long seed) {
        Random random = new Random(seed);
        ProviderOutcome.Status[] statuses = ProviderOutcome.Status.values();
        ProviderId[] providers = ProviderId.values();
        List<ProviderOutcome> liveOutcomes = IntStream.range(0, 1 + random.nextInt(4))
                .mapToObj(i -> new ProviderOutcome(providers[random.nextInt(providers.length)],
                        statuses[random.nextInt(statuses.length)], Duration.ofMillis(random.nextInt(1000))))
                .toList();
        boolean totalFailure = liveOutcomes.stream().noneMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        List<PricedItinerary> liveOffers = totalFailure ? List.of() : offers("L", random, random.nextInt(15));
        List<ProviderOutcome> storedOutcomes = List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(77)));
        List<PricedItinerary> staleOffers = offers("S", random, random.nextInt(15));
        OfferFilter filter = new OfferFilter(
                random.nextBoolean() ? Optional.of(BigDecimal.valueOf(20 + random.nextInt(60))) : Optional.empty(),
                random.nextBoolean() ? Set.of(CARRIERS[random.nextInt(CARRIERS.length)]) : Set.of());
        Duration window = random.nextBoolean() ? Duration.ZERO : Duration.ofMinutes(1 + random.nextInt(30));
        int pageSize = 1 + random.nextInt(5);

        StaleStore store = new StaleStore(staleOffers, storedOutcomes);
        FlightSearcher live = search -> new AggregatedResult(liveOffers, liveOutcomes);
        CachedFlightSearch cached = new CachedFlightSearch(live, store, TTL, pageSize, CLOCK, window,
                Duration.ofSeconds(5));

        SearchPage page = cached.firstPage(SEARCH, filter);

        boolean expectStale = totalFailure && !window.isZero();
        assertThat(page.stale()).as("stale (seed %d)", seed).isEqualTo(expectStale);
        if (expectStale) {
            assertThat(page.outcomes()).isEqualTo(storedOutcomes);
            assertThat(page.offers()).isEqualTo(reference(staleOffers, filter, pageSize));
            assertThat(page.offers()).allMatch(filter::matches);
            assertThat(page.next()).isEmpty();
            assertThat(page.previous()).isEmpty();
        } else if (totalFailure) {
            assertThat(page.offers()).isEmpty();
            assertThat(page.outcomes()).isEqualTo(liveOutcomes);
        } else {
            assertThat(page.outcomes()).isEqualTo(liveOutcomes);
            assertThat(page.offers()).isEqualTo(reference(liveOffers, filter, pageSize));
            assertThat(store.staleCalls).as("findStale not used (seed %d)", seed).isZero();
        }
    }

    private static List<PricedItinerary> reference(List<PricedItinerary> all, OfferFilter filter, int pageSize) {
        return all.stream().filter(filter::matches).sorted(OfferOrder.BY_PRICE_THEN_ID).limit(pageSize).toList();
    }

    private static List<PricedItinerary> offers(String prefix, Random random, int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> itinerary(prefix + "-" + i, CARRIERS[random.nextInt(CARRIERS.length)],
                        1 + random.nextInt(8) * 10))
                .toList();
    }

    private static PricedItinerary itinerary(String id, String carrier, int price) {
        FlightSegment segment = new FlightSegment(carrier, carrier + " Air", carrier + "100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO,
                new Money(BigDecimal.valueOf(price * 100L, 2), "EUR"));
    }

    /** A store with no fresh set and one stale set that applies the filter on read. */
    private static final class StaleStore implements ResultStore {
        private final List<PricedItinerary> staleOffers;
        private final ReadySetRef staleRef;
        final List<ResultSet> saved = new ArrayList<>();
        private final java.util.Map<UUID, List<PricedItinerary>> savedById = new java.util.HashMap<>();
        int staleCalls;

        StaleStore(List<PricedItinerary> staleOffers, List<ProviderOutcome> outcomes) {
            this.staleOffers = staleOffers;
            this.staleRef = new ReadySetRef(UUID.randomUUID(), outcomes, staleOffers.size(), NOW.minusSeconds(60));
        }

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            staleCalls++;
            return Optional.of(staleRef);
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.empty();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            List<PricedItinerary> matching = savedById.getOrDefault(set.id(), staleOffers).stream().filter(filter::matches)
                    .sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
            return new StoredPage(matching.stream().limit(limit).toList(), matching.size() > limit);
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            saved.add(set);
            UUID id = UUID.randomUUID();
            savedById.put(id, set.offers());
            return id;
        }
    }
}
