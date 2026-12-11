package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 2: writing offers in the Beta XML format and parsing them back yields the same offers.
 *
 * <p>Validates: Requirements 4.2, 4.3, 4.4, 4.5, 4.7, 6.2.
 */
class BetaRoundTripPropertyTest {

    private static final int CASES = 150;

    private final BetaXmlParser parser = new BetaXmlParser();

    static Stream<Arguments> seeds() {
        return LongStream.rangeClosed(1, CASES)
                .mapToObj(seed -> Arguments.of(seed, seed % 10 == 0 ? 0 : 5));
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 2: Beta parsing round trip [seed={0}]")
    @MethodSource("seeds")
    void parsingWrittenOffersReturnsTheSameOffers(long seed, int maxOffers) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.BETA, 0, maxOffers);

        List<ProviderOffer> parsed = parser.parse(BetaXmlTestWriter.write(offers));

        assertThat(parsed).as("seed=%d", seed).isEqualTo(offers);
        assertThat(parsed).as("seed=%d provider ids", seed).allMatch(o -> o.provider() == ProviderId.BETA);
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 2: Beta parsing round trip, empty list")
    @MethodSource("emptyCase")
    void emptyListRoundTrips(List<ProviderOffer> offers) {
        assertThat(parser.parse(BetaXmlTestWriter.write(offers))).as("seed=none (empty list)").isEmpty();
    }

    static Stream<Arguments> emptyCase() {
        return Stream.of(Arguments.of(List.<ProviderOffer>of()));
    }
}
