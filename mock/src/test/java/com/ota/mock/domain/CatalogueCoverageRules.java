package com.ota.mock.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The spec 001 and 008 coverage rules (six defect kinds) for one Catalogue Day, shared by the coverage tests. */
final class CatalogueCoverageRules {

    private static final int PROVIDER_COUNT = ProviderId.values().length;
    private static final Duration SHORT_LAYOVER_LIMIT = Duration.ofMinutes(30);
    private static final Duration LONG_LAYOVER_LIMIT = Duration.ofHours(12);

    private CatalogueCoverageRules() {
    }

    static List<CatalogueItinerary> itinerariesOn(FlightCatalogue catalogue, LocalDate day) {
        return catalogue.itineraries().stream()
                .filter(it -> it.departureDate().equals(day))
                .toList();
    }

    /** Requirements 3.3, 3.4, 3.6, 3.7, 3.8 of spec 001: every kind of itinerary is present. */
    static void assertKindsCovered(String where, List<CatalogueItinerary> itineraries) {
        assertExists(where, itineraries, "a direct itinerary", it -> it.segments().size() == 1);
        assertExists(where, itineraries, "a connecting itinerary", it -> it.segments().size() >= 2);

        assertExists(where, itineraries, "an itinerary offered by exactly one provider", it -> offers(it) == 1);
        assertExists(where, itineraries, "an itinerary offered by at least two providers", it -> offers(it) >= 2);
        assertExists(where, itineraries, "an itinerary offered by all providers", it -> offers(it) == PROVIDER_COUNT);

        assertExists(where, itineraries, "an invalid itinerary with a second leg departing before the first arrives",
                it -> it.defect() == Defect.SECOND_LEG_BEFORE_FIRST_ARRIVAL && layover(it).isNegative());
        assertExists(where, itineraries, "an invalid itinerary with a layover shorter than 30 minutes",
                it -> it.defect() == Defect.SHORT_LAYOVER
                        && !layover(it).isNegative() && layover(it).compareTo(SHORT_LAYOVER_LIMIT) < 0);
        assertExists(where, itineraries, "an invalid itinerary with mismatched connection airports",
                it -> it.defect() == Defect.AIRPORT_MISMATCH
                        && !it.segments().get(0).destination().equals(it.segments().get(1).origin()));
        assertExists(where, itineraries, "an invalid itinerary with a layover longer than 12 hours",
                it -> it.defect() == Defect.LONG_LAYOVER && layover(it).compareTo(LONG_LAYOVER_LIMIT) > 0);
        assertExists(where, itineraries, "an invalid itinerary with a segment arriving before it departs",
                it -> it.defect() == Defect.ARRIVAL_BEFORE_DEPARTURE
                        && it.segments().stream().anyMatch(s -> s.arrival().isBefore(s.departure())));
        assertExists(where, itineraries, "an invalid itinerary with a segment whose origin equals its destination",
                it -> it.defect() == Defect.SAME_ORIGIN_AND_DESTINATION
                        && it.segments().stream().anyMatch(s -> s.origin().equals(s.destination())));
    }

    /** Requirements 3.5, 3.6 of spec 001: shared itineraries differ in price; one is offered by all at distinct prices. */
    static void assertPricesCovered(String where, List<CatalogueItinerary> itineraries) {
        List<String> sameAmounts = itineraries.stream()
                .filter(it -> offers(it) >= 2)
                .filter(it -> distinctAmounts(it) < 2)
                .map(CatalogueItinerary::itineraryId)
                .toList();
        assertTrue(sameAmounts.isEmpty(),
                where + ": shared itineraries with identical prices in every provider: " + sameAmounts);

        assertExists(where, itineraries, "an itinerary offered by all providers at pairwise different prices",
                it -> offers(it) == PROVIDER_COUNT && distinctAmounts(it) == PROVIDER_COUNT);
    }

    private static int offers(CatalogueItinerary itinerary) {
        return itinerary.priceByProvider().size();
    }

    private static long distinctAmounts(CatalogueItinerary itinerary) {
        return itinerary.priceByProvider().values().stream().map(Money::amount).distinct().count();
    }

    /** Time between the first segment's arrival and the second segment's departure, on the schedule. */
    private static Duration layover(CatalogueItinerary itinerary) {
        Segment first = itinerary.segments().get(0);
        Segment second = itinerary.segments().get(1);
        return Duration.between(first.arrival(), second.departure());
    }

    private static void assertExists(String where, List<CatalogueItinerary> itineraries, String description,
                                     Predicate<CatalogueItinerary> condition) {
        assertTrue(itineraries.stream().anyMatch(condition), where + ": no " + description);
    }
}
