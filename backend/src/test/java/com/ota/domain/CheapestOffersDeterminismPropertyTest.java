package com.ota.domain;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CheapestOffersDeterminismPropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.5, 2.8</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 6: Selection is deterministic and idempotent")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 6: Selection is deterministic "
            + "and idempotent [seed={0}]")
    @MethodSource("seeds")
    void selectionIsDeterministicAndIdempotent(long seed) {
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        List<ProviderOffer> offers = seed % 2 == 0
                ? generator.collidingOffers(1, 40)
                : generator.mixedOffers(1, 40);

        List<ProviderOffer> first = CheapestOffers.select(offers);

        assertThat(CheapestOffers.select(offers)).as("second call, seed %d", seed).isEqualTo(first);
        assertThat(CheapestOffers.select(first)).as("select of select, seed %d", seed).isEqualTo(first);
    }
}
