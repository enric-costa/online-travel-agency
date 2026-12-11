package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Feature: 005_configurable_mock_volume, Property 4: A single itinerary is offered by every provider.
 *
 * <p>With a one-day window and a daily volume of exactly one, the catalogue holds one valid direct
 * itinerary offered by every provider at pairwise different prices, and a search returns it for
 * each provider.
 *
 * <p>Validates: Requirements 2.3, 3.4
 */
class CatalogueSingleItineraryPropertyTest {

    private static final int CASES = 150;
    private static final long SEED_OF_SEEDS = 20260505L;

    /** A seed and a start date; the string form is used in test names and messages. */
    record Case(long seed, LocalDate start) {
        @Override
        public String toString() {
            return "seed=" + seed + ", start=" + start;
        }
    }

    static Stream<Case> cases() {
        SplittableRandom random = new SplittableRandom(SEED_OF_SEEDS);
        LongStream seeds = LongStream.concat(
                LongStream.of(42L, 0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong).limit(CASES - 5L));
        return seeds.boxed().map(seed -> new Case(seed, LocalDate.of(2026, 1, 1).plusDays(random.nextInt(1500))));
    }

    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 4: A single itinerary is offered by every provider [{0}]")
    @MethodSource("cases")
    void singleItineraryIsOfferedByEveryProvider(Case c) {
        FlightCatalogue catalogue = CatalogueGenerator.generate(
                c.seed(), new CatalogueWindow(c.start(), 1), new DailyVolume(1, 1));

        assertEquals(1, catalogue.itineraries().size(), c + ": expected exactly one itinerary");
        CatalogueItinerary itinerary = catalogue.itineraries().getFirst();

        assertEquals(Defect.NONE, itinerary.defect(), c + ": itinerary must be valid");
        assertEquals(1, itinerary.segments().size(), c + ": itinerary must be direct");
        assertEquals(List.of(ProviderId.values()), List.copyOf(itinerary.priceByProvider().keySet()),
                c + ": every provider must offer the itinerary");
        long distinctAmounts = itinerary.priceByProvider().values().stream()
                .map(Money::amount).distinct().count();
        assertEquals(ProviderId.values().length, distinctAmounts, c + ": prices must be pairwise different");

        FlightSearch search = new FlightSearch(catalogue);
        Arrays.stream(ProviderId.values()).forEach(provider -> {
            List<ProviderOffer> offers = search.search(provider, SearchCriteria.any());
            assertEquals(1, offers.size(), c + ", provider=" + provider + ": search must return the itinerary");
            ProviderOffer offer = offers.getFirst();
            assertEquals(itinerary.segments(), offer.segments(), c + ", provider=" + provider + ": segments");
            assertTrue(offer.price().equals(itinerary.priceByProvider().get(provider)),
                    c + ", provider=" + provider + ": price");
        });
    }
}
