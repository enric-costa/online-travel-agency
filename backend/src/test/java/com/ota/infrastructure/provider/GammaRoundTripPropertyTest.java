package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class GammaRoundTripPropertyTest {

    private static final int CASES = 150;

    private final GammaCsvParser parser = new GammaCsvParser();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.9, 6.2</b>
     */
    @DisplayName("Feature: 002_provider_adapters, Property 4: Gamma parsing round trip")
    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 4: Gamma parsing round trip [seed={0}]")
    @MethodSource("seeds")
    void parsingWrittenOffersYieldsTheSameOffers(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.GAMMA, 1, 8);

        List<ProviderOffer> parsed = parser.parse(GammaCsvTestWriter.write(offers));

        assertThat(parsed).as("round trip failed for seed %d", seed).isEqualTo(offers);
        assertThat(parsed).as("provider id, seed %d", seed)
                .allSatisfy(offer -> assertThat(offer.provider()).isEqualTo(ProviderId.GAMMA));
        assertThat(parsed).as("carrier code, seed %d", seed)
                .flatExtracting(ProviderOffer::segments)
                .allSatisfy(segment -> assertThat(segment.carrierCode())
                        .isEqualTo(segment.flightNumber().substring(0, 2)));
    }

    @DisplayName("Feature: 002_provider_adapters, Property 4: Gamma parsing round trip (empty list)")
    @Test
    void emptyListRoundTrips() {
        assertThat(parser.parse(GammaCsvTestWriter.write(List.of()))).isEmpty();
    }
}
