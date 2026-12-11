package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchCasePropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final CatalogueWindow WINDOW = new CatalogueWindow(LocalDate.of(2026, 1, 1), 3);

    private static final long MASTER_SEED = 20240605L;
    private static final int RANDOM_CASES = 120;

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms);
    }

    // Feature: 001_mock_provider_service, Property 5: Airport codes are case-insensitive
    // Validates: Requirements 2.6
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 5: Airport codes are case-insensitive [seed={0}]")
    @MethodSource("seeds")
    void anyLetterCaseOfTheAirportCodesGivesTheUpperCaseResult(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        CatalogueWindow window = new CatalogueWindow(WINDOW.startDate(), 1 + random.nextInt(3));
        FlightCatalogue catalogue = CatalogueGenerator.generate(seed, window, VOLUME);
        FlightSearch search = new FlightSearch(catalogue);

        ProviderId provider = ProviderId.values()[random.nextInt(ProviderId.values().length)];
        // Pick a route that the chosen provider really offers, so the result is non-empty.
        List<CatalogueItinerary> offered = catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.priceByProvider().containsKey(provider))
                .filter(itinerary -> !itinerary.segments().isEmpty())
                .toList();
        assertThat(offered).as("seed=%d: provider %s offers no itinerary", seed, provider).isNotEmpty();
        CatalogueItinerary chosen = offered.get(random.nextInt(offered.size()));
        String origin = chosen.segments().getFirst().origin();
        String destination = chosen.segments().getLast().destination();
        LocalDate date = chosen.departureDate();

        List<ProviderOffer> expected = search.search(provider, criteria(origin, destination, date));
        assertThat(expected)
                .as("seed=%d: upper-case search %s->%s on %s for %s must be non-empty",
                        seed, origin, destination, date, provider)
                .isNotEmpty();

        String originVariant = randomCase(origin, random);
        String destinationVariant = randomCase(destination, random);
        List<ProviderOffer> actual =
                search.search(provider, criteria(originVariant, destinationVariant, date));

        assertThat(actual)
                .as("seed=%d: search %s->%s must equal the upper-case search %s->%s on %s for %s",
                        seed, originVariant, destinationVariant, origin, destination, date, provider)
                .isEqualTo(expected);

        // Same property with the date filter absent.
        List<ProviderOffer> expectedAnyDate = search.search(provider, criteria(origin, destination, Optional.empty()));
        List<ProviderOffer> actualAnyDate =
                search.search(provider, criteria(originVariant, destinationVariant, Optional.empty()));
        assertThat(actualAnyDate)
                .as("seed=%d: date-less search %s->%s must equal the upper-case search %s->%s for %s",
                        seed, originVariant, destinationVariant, origin, destination, provider)
                .isNotEmpty()
                .isEqualTo(expectedAnyDate);
    }

    private static SearchCriteria criteria(String origin, String destination, Optional<LocalDate> date) {
        return new SearchCriteria(Optional.of(origin), Optional.of(destination), date);
    }

    private static SearchCriteria criteria(String origin, String destination, LocalDate date) {
        return new SearchCriteria(Optional.of(origin), Optional.of(destination), Optional.of(date));
    }

    private static String randomCase(String code, SplittableRandom random) {
        StringBuilder variant = new StringBuilder(code.length());
        for (char letter : code.toCharArray()) {
            variant.append(random.nextBoolean() ? Character.toLowerCase(letter) : Character.toUpperCase(letter));
        }
        return variant.toString();
    }
}
