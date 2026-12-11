package com.ota.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ItineraryKeySegmentOrderPropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.4</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 3: Segment order is part of the identity")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 3: Segment order is part of "
            + "the identity [seed={0}]")
    @MethodSource("seeds")
    void segmentOrderIsPartOfTheIdentity(long seed) {
        Random random = new Random(seed);
        ProviderOffer offer = offerWithDistinctSegments(seed, 2 + random.nextInt(5));
        int size = offer.segments().size();
        assertThat(size).isGreaterThanOrEqualTo(2);

        List<Integer> permutation = nonIdentityPermutation(size, random);
        List<FlightSegment> permuted = permutation.stream().map(offer.segments()::get).toList();
        ProviderOffer permutedOffer = new ProviderOffer(offer.provider(), offer.offerId(), permuted, offer.price());

        assertThat(ItineraryKey.of(permutedOffer))
                .as("key of permutation %s for seed %d", permutation, seed)
                .isNotEqualTo(ItineraryKey.of(offer));
        assertThat(ItineraryKey.of(permutedOffer).asText())
                .as("text of permutation %s for seed %d", permutation, seed)
                .isNotEqualTo(ItineraryKey.of(offer).asText());
    }

    /** Segments whose keys are pairwise different, so that any non-identity permutation reorders distinct keys. */
    private static ProviderOffer offerWithDistinctSegments(long seed, int wanted) {
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        Map<ItineraryKey, FlightSegment> distinct = new LinkedHashMap<>();
        for (int attempt = 0; attempt < 20 && distinct.size() < wanted; attempt++) {
            generator.mixedOffers(wanted, wanted + 4).forEach(offer -> offer.segments().forEach(segment ->
                    distinct.putIfAbsent(ItineraryKey.of(new ProviderOffer(offer.provider(), offer.offerId(),
                            List.of(segment), offer.price())), segment)));
        }
        List<FlightSegment> segments = distinct.values().stream().limit(wanted).toList();
        ProviderOffer source = generator.mixedOffers(1, 1).getFirst();
        return new ProviderOffer(source.provider(), source.offerId(), segments, source.price());
    }

    private static List<Integer> nonIdentityPermutation(int size, Random random) {
        List<Integer> identity = IntStream.range(0, size).boxed().toList();
        List<Integer> permutation = new ArrayList<>(identity);
        do {
            Collections.shuffle(permutation, random);
        } while (permutation.equals(identity));
        return permutation;
    }
}
