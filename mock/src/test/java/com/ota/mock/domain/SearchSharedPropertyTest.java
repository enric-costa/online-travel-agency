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

class SearchSharedPropertyTest {

    private static final DailyVolume VOLUME = new DailyVolume(10, 60);

    private static final CatalogueWindow WINDOW = new CatalogueWindow(LocalDate.of(2026, 1, 1), 3);

    private static final long MASTER_SEED = 60606060L;
    private static final int RANDOM_CASES = 120;

    /** Edge-case seeds plus a reproducible stream of pseudo-random seeds (at least 100 cases). */
    static Stream<Long> seeds() {
        Stream<Long> edges = Stream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE);
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        Stream<Long> randoms = LongStream.generate(random::nextLong).limit(RANDOM_CASES).boxed();
        return Stream.concat(edges, randoms);
    }

    // Feature: 001_mock_provider_service, Property 6: Shared itineraries differ only by price across providers
    // Validates: Requirements 4.2
    @ParameterizedTest(name = "Feature: 001_mock_provider_service, Property 6: Shared itineraries differ only by price across providers [seed={0}]")
    @MethodSource("seeds")
    void sharedItinerariesHaveIdenticalSegmentsAcrossProviders(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        CatalogueWindow window = new CatalogueWindow(WINDOW.startDate(), 1 + random.nextInt(3));
        FlightCatalogue catalogue = CatalogueGenerator.generate(seed, window, VOLUME);
        FlightSearch search = new FlightSearch(catalogue);

        List<CatalogueItinerary> shared = catalogue.itineraries().stream()
                .filter(itinerary -> itinerary.priceByProvider().size() >= 2)
                .toList();
        assertThat(shared)
                .as("seed=%d: catalogue must contain itineraries offered by several providers", seed)
                .isNotEmpty();

        shared.forEach(itinerary -> {
            LocalDate date = itinerary.departureDate();
            SearchCriteria criteria = new SearchCriteria(
                    Optional.of(itinerary.segments().getFirst().origin()),
                    Optional.of(itinerary.segments().getLast().destination()),
                    Optional.of(date));
            List<ProviderOffer> offers = itinerary.priceByProvider().keySet().stream()
                    .map(provider -> offerFor(search, provider, itinerary, criteria))
                    .flatMap(Optional::stream)
                    .toList();

            assertThat(offers)
                    .as("seed=%d date=%s itinerary=%s: every offering provider must return it",
                            seed, date, itinerary.itineraryId())
                    .hasSize(itinerary.priceByProvider().size());

            List<Segment> reference = offers.getFirst().segments();
            offers.forEach(offer -> assertThat(offer.segments())
                    .as("seed=%d date=%s itinerary=%s: segments of %s must equal those of %s",
                            seed, date, itinerary.itineraryId(), offer.offerId(), offers.getFirst().offerId())
                    .isEqualTo(reference));

            assertThat(offers.stream().map(ProviderOffer::provider).distinct().count())
                    .as("seed=%d itinerary=%s: one offer per offering provider", seed, itinerary.itineraryId())
                    .isEqualTo(offers.size());
            assertThat(offers.stream().map(ProviderOffer::offerId).distinct().count())
                    .as("seed=%d itinerary=%s: offer ids must be distinct per provider", seed, itinerary.itineraryId())
                    .isEqualTo(offers.size());
        });
    }

    private static Optional<ProviderOffer> offerFor(FlightSearch search, ProviderId provider,
                                                    CatalogueItinerary itinerary, SearchCriteria criteria) {
        String offerId = provider.name() + "-" + itinerary.itineraryId();
        return search.search(provider, criteria).stream()
                .filter(offer -> offer.offerId().equals(offerId))
                .findFirst();
    }
}
