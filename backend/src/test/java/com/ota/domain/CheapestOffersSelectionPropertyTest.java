package com.ota.domain;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CheapestOffersSelectionPropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 5: Selection keeps exactly the cheapest "
            + "offer per key")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 5: Selection keeps exactly "
            + "the cheapest offer per key [seed={0}]")
    @MethodSource("seeds")
    void selectionKeepsExactlyTheCheapestOfferPerKey(long seed) {
        List<ProviderOffer> input = new CollidingOfferGenerator(seed).collidingOffers(1, 30);

        List<ProviderOffer> selected = CheapestOffers.select(input);

        Map<ItineraryKey, List<ProviderOffer>> byKey = input.stream()
                .collect(Collectors.groupingBy(ItineraryKey::of, LinkedHashMap::new, Collectors.toList()));

        // (a) distinct keys of the input, each once, in order of first appearance
        assertThat(selected.stream().map(ItineraryKey::of).toList())
                .containsExactlyElementsOf(byKey.keySet());

        for (int i = 0; i < selected.size(); i++) {
            ProviderOffer winner = selected.get(i);
            List<ProviderOffer> group = byKey.get(ItineraryKey.of(winner));

            // (b) the same instance as an input element
            assertThat(input).anySatisfy(offer -> assertThat(offer).isSameAs(winner));

            // (c) minimum amount of the key
            var minAmount = group.stream().map(o -> o.price().amount()).min(Comparator.naturalOrder()).orElseThrow();
            assertThat(winner.price().amount()).isEqualByComparingTo(minAmount);

            // (d) smallest provider among the minimum-amount offers
            List<ProviderOffer> cheapest = group.stream()
                    .filter(o -> o.price().amount().compareTo(minAmount) == 0)
                    .toList();
            ProviderId minProvider = cheapest.stream().map(ProviderOffer::provider)
                    .min(Comparator.naturalOrder()).orElseThrow();
            assertThat(winner.provider()).isEqualTo(minProvider);

            // (e) first in input order among those
            ProviderOffer first = cheapest.stream().filter(o -> o.provider() == minProvider).findFirst().orElseThrow();
            assertThat(winner).isSameAs(first);
        }
    }
}
