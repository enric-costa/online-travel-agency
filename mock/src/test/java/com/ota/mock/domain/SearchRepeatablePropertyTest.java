package com.ota.mock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchRepeatablePropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final CatalogueWindow WINDOW = new CatalogueWindow(LocalDate.of(2026, 1, 1), 3);

    private static final long MASTER_SEED = 20240607L;
    private static final int RANDOM_CASES = 120;
    private static final long EPOCH_DAY_RANGE = 20_000L;

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms);
    }

    // Feature: 001_mock_provider_service, Property 7: Search is repeatable
    // Validates: Requirements 4.3
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 7: Search is repeatable [seed={0}]")
    @MethodSource("seeds")
    void sameSeedAndCriteriaGiveEqualOrderedLists(long seed) {
        // Two catalogues generated independently from the same seed, each with its own search instance.
        SplittableRandom random = new SplittableRandom(seed);
        CatalogueWindow window = new CatalogueWindow(WINDOW.startDate(), 1 + random.nextInt(3));
        FlightCatalogue firstCatalogue = CatalogueGenerator.generate(seed, window, VOLUME);
        FlightCatalogue secondCatalogue = CatalogueGenerator.generate(seed, window, VOLUME);
        FlightSearch firstSearch = new FlightSearch(firstCatalogue);
        FlightSearch secondSearch = new FlightSearch(secondCatalogue);

        ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
        SearchCriteria criteria = criteriaFor(firstCatalogue, window, random);

        List<ProviderOffer> first = firstSearch.search(provider, criteria);
        List<ProviderOffer> second = secondSearch.search(provider, criteria);
        List<ProviderOffer> again = firstSearch.search(provider, criteria);

        assertThat(second)
                .as("seed=%d provider=%s criteria=%s: search over an independently generated catalogue", seed, provider, criteria)
                .containsExactlyElementsOf(first);
        assertThat(again)
                .as("seed=%d provider=%s criteria=%s: second search on the same instance", seed, provider, criteria)
                .containsExactlyElementsOf(first);
    }

    /** Each filter is independently present or absent; all absent is SearchCriteria.any(). */
    private static SearchCriteria criteriaFor(FlightCatalogue catalogue, CatalogueWindow window,
                                              SplittableRandom random) {
        if (random.nextInt(8) == 0) {
            return SearchCriteria.any();
        }
        List<CatalogueItinerary> itineraries = catalogue.itineraries();
        CatalogueItinerary itinerary = itineraries.get(random.nextInt(itineraries.size()));
        List<String> airports = catalogue.airports();
        boolean knownRoute = random.nextBoolean();
        String origin = knownRoute ? itinerary.segments().getFirst().origin()
                : airports.get(random.nextInt(airports.size()));
        String destination = knownRoute ? itinerary.segments().getLast().destination()
                : airports.get(random.nextInt(airports.size()));
        LocalDate date = window.dates().get(random.nextInt(window.days()));
        return new SearchCriteria(
                random.nextBoolean() ? Optional.of(origin) : Optional.empty(),
                random.nextBoolean() ? Optional.of(destination) : Optional.empty(),
                random.nextBoolean() ? Optional.of(date) : Optional.empty());
    }
}
