package com.ota.domain;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ItineraryKeyIgnoresNonKeyFieldsPropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.1, 1.2, 1.5, 1.9, 1.10</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 1: The key ignores every non-key field")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 1: The key ignores every "
            + "non-key field [seed={0}]")
    @MethodSource("seeds")
    void keyIgnoresEveryNonKeyField(long seed) {
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        List<ProviderOffer> offers = generator.mixedOffers(1, 8);

        IntStream.range(0, offers.size()).forEach(index -> {
            ProviderOffer offer = offers.get(index);
            ProviderOffer clone = generator.cloneOf(offer, index);

            ItineraryKey key = ItineraryKey.of(offer);
            ItineraryKey cloneKey = ItineraryKey.of(clone);

            assertThat(cloneKey).as("key of clone for seed %d", seed).isEqualTo(key);
            assertThat(cloneKey.hashCode()).as("hash of clone for seed %d", seed).isEqualTo(key.hashCode());
            assertThat(cloneKey.asText()).as("text of clone for seed %d", seed).isEqualTo(key.asText());
            assertThat(ItineraryKey.of(offer)).as("same offer keyed twice for seed %d", seed).isEqualTo(key);
            assertThat(ItineraryKey.of(offer).asText()).isEqualTo(key.asText());
        });
    }
}
