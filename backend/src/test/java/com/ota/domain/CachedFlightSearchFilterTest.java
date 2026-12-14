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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Filter behaviour of {@link CachedFlightSearch} and {@link UnpagedFlightSearch} over a fake store that
 * applies the filter on read, as the Postgres adapter does.
 */
class CachedFlightSearchFilterTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));
    private static final int PAGE_SIZE = 2;
    private static final String[] CARRIERS = {"IB", "VY", "AF", "LH"};

    private final FakeStore store = new FakeStore();
    private final FakeLive live = new FakeLive();
    private final CachedFlightSearch cached = new CachedFlightSearch(live, store, TTL, PAGE_SIZE, CLOCK);

    private static final OfferFilter IB_ONLY = new OfferFilter(Optional.empty(), Set.of("ib"));
    private static final OfferFilter UP_TO_30 = new OfferFilter(Optional.of(new BigDecimal("30")), Set.of());

    /** Five offers: IB 10, VY 20, IB 30, VY 40, AF 50. */
    private static List<PricedItinerary> fiveOffers() {
        return List.of(itinerary("A", "IB", 10), itinerary("B", "VY", 20), itinerary("C", "IB", 30),
                itinerary("D", "VY", 40), itinerary("E", "AF", 50));
    }

    @Test
    @DisplayName("the saved set is unfiltered even when the first search has a filter")
    void savedSetIsUnfiltered() {
        live.result = complete(fiveOffers());

        SearchPage page = cached.firstPage(SEARCH, IB_ONLY);

        assertThat(store.saved).hasSize(1);
        assertThat(store.saved.getFirst().offers()).isEqualTo(live.result.itineraries());
        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("A", "C");
    }

    @Test
    @DisplayName("a miss filters and sorts the live result and pages it with cursors that carry the filter")
    void missFiltersTheLiveResult() {
        live.result = complete(fiveOffers());
        OfferFilter filter = new OfferFilter(Optional.of(new BigDecimal("40")), Set.of("VY", "IB"));

        SearchPage page = cached.firstPage(SEARCH, filter);

        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("A", "B");
        assertThat(page.previous()).isEmpty();
        assertThat(page.next()).get().extracting(PageAnchor::filter).isEqualTo(filter);
        SearchPage second = cached.page(SEARCH, page.next().orElseThrow());
        assertThat(second.offers()).extracting(PricedItinerary::itineraryId).containsExactly("C", "D");
        assertThat(second.next()).isEmpty();
    }

    @Test
    @DisplayName("a hit reads the filtered page from the store")
    void hitFiltersInTheStore() {
        live.result = complete(fiveOffers());
        cached.firstPage(SEARCH, OfferFilter.NONE);

        SearchPage page = cached.firstPage(SEARCH, UP_TO_30);

        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("A", "B");
        assertThat(page.next()).get().extracting(PageAnchor::filter).isEqualTo(UP_TO_30);
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.lastFilter).isEqualTo(UP_TO_30);
    }

    @Test
    @DisplayName("a first page reports the number of matching offers, a later page does not")
    void firstPageReportsTheTotal() {
        live.result = complete(fiveOffers());
        SearchPage unfiltered = cached.firstPage(SEARCH, OfferFilter.NONE);
        SearchPage ibOnly = cached.firstPage(SEARCH, IB_ONLY);
        SearchPage upTo30 = cached.firstPage(SEARCH, UP_TO_30);
        assertThat(unfiltered.total()).hasValue(5);
        assertThat(ibOnly.total()).hasValue(2);
        assertThat(upTo30.total()).hasValue(3);
        assertThat(cached.page(SEARCH, unfiltered.next().orElseThrow()).total()).isEmpty();
    }

    @Test
    @DisplayName("a miss answered from the live result also reports the total")
    void liveFirstPageReportsTheTotal() {
        live.result = complete(fiveOffers());
        store.failBegins = true;
        store.failSaves = true;
        assertThat(cached.firstPage(SEARCH, new OfferFilter(Optional.empty(), Set.of("VY", "IB"))).total())
                .hasValue(4);
    }

    @Test
    @DisplayName("a second search with another filter calls no provider and saves nothing")
    void secondFilterDoesNotCallProviders() {
        live.result = complete(fiveOffers());
        cached.firstPage(SEARCH, IB_ONLY);

        SearchPage other = cached.firstPage(SEARCH, new OfferFilter(Optional.empty(), Set.of("AF")));

        assertThat(live.calls).isEqualTo(1);
        assertThat(store.saved).hasSize(1);
        assertThat(other.offers()).extracting(PricedItinerary::itineraryId).containsExactly("E");
        assertThat(other.next()).isEmpty();
    }

    @Test
    @DisplayName("a failed save answers the filtered live page with no next cursor")
    void failedSaveFiltersWithoutCursor() {
        live.result = complete(fiveOffers());
        store.failBegins = true;
        store.failSaves = true;

        SearchPage page = cached.firstPage(SEARCH, new OfferFilter(Optional.empty(), Set.of("VY", "IB")));

        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("A", "B");
        assertThat(page.next()).isEmpty();
        assertThat(page.previous()).isEmpty();
    }

    @Test
    @DisplayName("a failed read falls back to the live result, filtered")
    void failedReadFallsBackToFilteredLive() {
        live.result = complete(fiveOffers());
        store.failReads = true;

        SearchPage page = cached.firstPage(SEARCH, UP_TO_30);

        assertThat(live.calls).isEqualTo(1);
        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("A", "B");
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
    }

    @Test
    @DisplayName("a failed page read of a stored set raises PageUnavailableException")
    void failedPageReadIsUnavailable() {
        live.result = complete(fiveOffers());
        cached.firstPage(SEARCH, OfferFilter.NONE);
        store.failPages = true;

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> cached.firstPage(SEARCH, IB_ONLY))
                .isInstanceOf(PageUnavailableException.class);
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("a filter matching nothing gives an empty page with the statuses, on the miss and on the hit")
    void emptyMatchKeepsStatuses() {
        live.result = complete(fiveOffers());
        OfferFilter nothing = new OfferFilter(Optional.of(new BigDecimal("5")), Set.of());

        SearchPage miss = cached.firstPage(SEARCH, nothing);
        SearchPage hit = cached.firstPage(SEARCH, nothing);

        for (SearchPage page : List.of(miss, hit)) {
            assertThat(page.offers()).isEmpty();
            assertThat(page.next()).isEmpty();
            assertThat(page.previous()).isEmpty();
            assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        }
        assertThat(live.calls).isEqualTo(1);
    }

    @Test
    @DisplayName("a total failure answers the same whatever the filter and is not saved")
    void totalFailureIgnoresFilter() {
        live.result = new AggregatedResult(List.of(), List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.FAILED, Duration.ofMillis(1))));

        SearchPage page = cached.firstPage(SEARCH, IB_ONLY);

        assertThat(page.offers()).isEmpty();
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
        assertThat(store.saved).isEmpty();
    }

    @Test
    @DisplayName("with the store disabled the filter applies to the live result and there are no cursors")
    void unpagedAppliesTheFilter() {
        live.result = complete(fiveOffers());
        UnpagedFlightSearch unpaged = new UnpagedFlightSearch(live);

        SearchPage page = unpaged.firstPage(SEARCH,
                new OfferFilter(Optional.of(new BigDecimal("40")), Set.of("VY")));

        assertThat(page.offers()).extracting(PricedItinerary::itineraryId).containsExactly("B", "D");
        assertThat(page.next()).isEmpty();
        assertThat(page.previous()).isEmpty();
        assertThat(page.outcomes()).isEqualTo(live.result.outcomes());
    }

    /** <b>Validates: Requirements 6.5</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 6: Cursors carry the filter of their page")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 6: Cursors carry the filter of their "
            + "page [seed={0}]")
    @MethodSource("seeds")
    void cursorsCarryTheFilterOfTheSearch(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = IntStream.range(0, 5 + random.nextInt(30))
                .mapToObj(i -> itinerary("I-" + i, CARRIERS[random.nextInt(CARRIERS.length)], 1 + random.nextInt(8) * 10))
                .toList();
        OfferFilter filter = new OfferFilter(
                random.nextBoolean() ? Optional.of(BigDecimal.valueOf(20 + random.nextInt(60))) : Optional.empty(),
                random.nextBoolean() ? Set.of(CARRIERS[random.nextInt(CARRIERS.length)]) : Set.of());
        int pageSize = 1 + random.nextInt(5);
        FakeLive fakeLive = new FakeLive();
        fakeLive.result = complete(offers);
        CachedFlightSearch search = new CachedFlightSearch(fakeLive, new FakeStore(), TTL, pageSize, CLOCK);

        List<SearchPage> pages = new ArrayList<>();
        pages.add(search.firstPage(SEARCH, filter));
        pages.add(search.firstPage(SEARCH, filter));
        SearchPage page = pages.getLast();
        while (page.next().isPresent()) {
            page = search.page(SEARCH, page.next().get());
            pages.add(page);
        }
        while (page.previous().isPresent()) {
            page = search.page(SEARCH, page.previous().get());
            pages.add(page);
        }

        assertThat(pages).allSatisfy(p -> {
            assertThat(p.next().map(PageAnchor::filter)).as("next (seed %d)", seed).isIn(Optional.empty(), Optional.of(filter));
            assertThat(p.previous().map(PageAnchor::filter)).as("previous (seed %d)", seed).isIn(Optional.empty(), Optional.of(filter));
            assertThat(p.offers()).allMatch(filter::matches);
        });
        assertThat(fakeLive.calls).isEqualTo(1);
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 100);
    }

    private static AggregatedResult complete(List<PricedItinerary> offers) {
        return new AggregatedResult(offers, List.of(
                new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)),
                new ProviderOutcome(ProviderId.BETA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(20))));
    }

    private static PricedItinerary itinerary(String id, String carrier, int price) {
        FlightSegment segment = new FlightSegment(carrier, carrier + " Air", carrier + "100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.ALPHA, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO,
                new Money(BigDecimal.valueOf(price * 100L, 2), "EUR"));
    }

    private static final class FakeLive implements FlightSearcher {
        AggregatedResult result;
        int calls;

        @Override
        public AggregatedResult search(FlightSearch search) {
            calls++;
            return result;
        }
    }

    private static final class FakeStore implements ResultStore {
        final List<ResultSet> saved = new ArrayList<>();
        final List<UUID> ids = new ArrayList<>();
        OfferFilter lastFilter;
        boolean failReads;
        boolean failPages;
        boolean failSaves;
        boolean failBegins;

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            if (failReads) {
                throw new IllegalStateException("read failed");
            }
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && now.isBefore(set.expiresAt())) {
                    return Optional.of(ref(i));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, java.time.Duration window) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && !now.isBefore(set.expiresAt())
                        && set.expiresAt().isAfter(now.minus(window))) {
                    return Optional.of(ref(i));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            int i = ids.indexOf(id);
            return i < 0 || !now.isBefore(saved.get(i).expiresAt()) ? Optional.empty() : Optional.of(ref(i));
        }

        private ReadySetRef ref(int i) {
            ResultSet set = saved.get(i);
            return new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(), set.expiresAt());
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            if (failPages) {
                throw new IllegalStateException("page read failed");
            }
            lastFilter = filter;
            boolean forward = direction == Direction.FORWARD;
            List<PricedItinerary> candidates = OfferOrder.firstOf(saved.get(ids.indexOf(set.id())).offers(),
                    Integer.MAX_VALUE).stream()
                    .filter(filter::matches)
                    .filter(o -> from.isEmpty() || (forward ? compare(o, from.get()) > 0 : compare(o, from.get()) < 0))
                    .toList();
            List<PricedItinerary> page = forward
                    ? candidates.subList(0, Math.min(limit, candidates.size()))
                    : candidates.subList(Math.max(0, candidates.size() - limit), candidates.size());
            return new StoredPage(page, candidates.size() > limit);
        }

        private static int compare(PricedItinerary offer, SortPosition position) {
            int byPrice = offer.finalPrice().amount().compareTo(position.price());
            return byPrice != 0 ? byPrice : offer.itineraryId().compareTo(position.itineraryId());
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            if (failBegins) {
                throw new IllegalStateException("begin failed");
            }
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            if (failSaves) {
                throw new IllegalStateException("save failed");
            }
            saved.add(set);
            UUID id = UUID.randomUUID();
            ids.add(id);
            return id;
        }
    }
}
