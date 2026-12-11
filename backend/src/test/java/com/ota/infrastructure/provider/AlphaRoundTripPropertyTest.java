package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class AlphaRoundTripPropertyTest {

    private static final int CASES = 150;

    private final AlphaJsonParser parser = new AlphaJsonParser();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 3.2, 3.3, 3.4, 3.5, 3.6, 6.2</b>
     */
    @DisplayName("Feature: 002_provider_adapters, Property 1: Alpha parsing round trip")
    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 1: Alpha parsing round trip [seed={0}]")
    @MethodSource("seeds")
    void parsingWrittenOffersYieldsTheSameOffers(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 1, 8);

        List<ProviderOffer> parsed = parser.parse(AlphaJsonTestWriter.write(offers));

        assertThat(parsed).as("round trip failed for seed %d", seed).isEqualTo(offers);
        assertThat(parsed).as("provider id, seed %d", seed)
                .allSatisfy(offer -> assertThat(offer.provider()).isEqualTo(ProviderId.ALPHA));
    }

    @DisplayName("Feature: 002_provider_adapters, Property 1: Alpha parsing round trip (empty list)")
    @org.junit.jupiter.api.Test
    void emptyListRoundTrips() {
        assertThat(parser.parse(AlphaJsonTestWriter.write(List.of()))).isEmpty();
    }
}
