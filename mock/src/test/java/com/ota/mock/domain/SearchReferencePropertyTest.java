package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 4: FlightSearch.search returns exactly what a brute-force filter of the catalogue selects,
 * for every combination of present and absent origin, destination and date.
 */
class SearchReferencePropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final int CASES = 150;
    /** A multiple of 8, so every present/absent combination is exercised for every seed. */
    private static final int QUERIES_PER_SEED = 24;

    private static final Comparator<ProviderOffer> ORDER = Comparator
            .comparing((ProviderOffer offer) -> offer.segments().getFirst().departure())
            .thenComparing(ProviderOffer::offerId);

    /** Edge-case seeds first, then a fixed pseudo-random sequence so runs are reproducible. */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(20260404L);
        return Stream.concat(edges, LongStream.generate(random::nextLong).limit(CASES).boxed());
    }

    /**
     * Feature: 001_mock_provider_service, Property 4: Search equals the reference filter
     * <p><b>Validates: Requirements 2.2, 2.7, 2.8, 2.9, 4.1</b>
     */
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 4: Search equals the reference filter [seed={0}]")
    @MethodSource("seeds")
    void searchEqualsReferenceFilter(long seed) {
        SplittableRandom random = new SplittableRandom(seed ^ 0x5DEECE66DL);
        CatalogueWindow window = new CatalogueWindow(START, 1 + random.nextInt(3));
        FlightCatalogue catalogue = CatalogueGenerator.generate(seed, window, VOLUME);
        FlightSearch search = new FlightSearch(catalogue);

        IntStream.range(0, QUERIES_PER_SEED).forEach(query -> {
            ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
            SearchCriteria criteria = randomCriteria(catalogue, window, query % 8, random);

            List<ProviderOffer> actual = search.search(provider, criteria);
            List<String> expected = referenceOfferIds(catalogue, window, provider, criteria);

            String context = "seed=" + seed + " window=" + window + " query=" + query
                    + " provider=" + provider + " " + criteria;
            List<String> actualIds = actual.stream().map(ProviderOffer::offerId).toList();
            assertEquals(expected.size(), actualIds.size(), context + ": result size");
            assertEquals(Set.copyOf(expected), Set.copyOf(actualIds), context + ": offer ids");
            assertEquals(actual.stream().sorted(ORDER).map(ProviderOffer::offerId).toList(), actualIds,
                    context + ": sorted by first departure then offerId");
            if (criteria.equals(SearchCriteria.any())) {
                assertEquals(catalogue.itineraries().stream()
                        .filter(it -> it.priceByProvider().containsKey(provider)).count(), actual.size(),
                        context + ": no criteria returns every itinerary the provider offers");
            }
            criteria.date().filter(date -> !window.contains(date))
                    .ifPresent(date -> assertTrue(actual.isEmpty(), context + ": out-of-window date is empty"));
        });
    }

    /**
     * Bit 0 = origin present, bit 1 = destination present, bit 2 = date present. Values come from a real
     * itinerary half the time, so results are often non-empty; dates fall inside or outside the window.
     */
    private static SearchCriteria randomCriteria(FlightCatalogue catalogue, CatalogueWindow window, int mask,
                                                 SplittableRandom random) {
        List<String> airports = catalogue.airports();
        CatalogueItinerary itinerary = catalogue.itineraries().get(random.nextInt(catalogue.itineraries().size()));
        boolean fromItinerary = random.nextBoolean();

        Optional<String> origin = (mask & 1) == 0 ? Optional.empty() : Optional.of(fromItinerary
                ? itinerary.segments().getFirst().origin() : airports.get(random.nextInt(airports.size())));
        Optional<String> destination = (mask & 2) == 0 ? Optional.empty() : Optional.of(fromItinerary
                ? itinerary.segments().getLast().destination() : airports.get(random.nextInt(airports.size())));
        Optional<LocalDate> date = (mask & 4) == 0 ? Optional.empty() : Optional.of(randomDate(window, random));
        return new SearchCriteria(origin, destination, date);
    }

    /** Inside the window two times in three, otherwise up to three days before or after it. */
    private static LocalDate randomDate(CatalogueWindow window, SplittableRandom random) {
        if (random.nextInt(3) < 2) {
            return window.startDate().plusDays(random.nextInt(window.days()));
        }
        int offset = 1 + random.nextInt(3);
        return random.nextBoolean()
                ? window.startDate().minusDays(offset)
                : window.startDate().plusDays(window.days() - 1L + offset);
    }

    /** Brute force: provider membership plus every present criterion; no criteria selects everything offered. */
    private static List<String> referenceOfferIds(FlightCatalogue catalogue, CatalogueWindow window,
                                                  ProviderId provider, SearchCriteria criteria) {
        return catalogue.itineraries().stream()
                .filter(it -> it.priceByProvider().containsKey(provider))
                .filter(it -> criteria.origin().map(it.segments().getFirst().origin()::equals).orElse(true))
                .filter(it -> criteria.destination().map(it.segments().getLast().destination()::equals).orElse(true))
                .filter(it -> criteria.date().map(it.departureDate()::equals).orElse(true))
                .map(it -> provider.name() + "-" + it.itineraryId())
                .collect(Collectors.toList());
    }
}
