package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class StreamingParsePropertyTest {

    private static final int CASES = 150;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 4.2</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (alpha)")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (alpha) [seed={0}]")
    @MethodSource("seeds")
    void alphaStreamEqualsList(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 0, 8);
        assertStreamEqualsList(new AlphaJsonParser(), AlphaJsonTestWriter.write(offers), seed);
    }

    /**
     * <b>Validates: Requirements 4.2</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (beta)")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (beta) [seed={0}]")
    @MethodSource("seeds")
    void betaStreamEqualsList(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.BETA, 0, 8);
        assertStreamEqualsList(new BetaXmlParser(), BetaXmlTestWriter.write(offers), seed);
    }

    /**
     * <b>Validates: Requirements 4.2</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (gamma)")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 1: Streaming parse equals list parse (gamma) [seed={0}]")
    @MethodSource("seeds")
    void gammaStreamEqualsList(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.GAMMA, 0, 8);
        assertStreamEqualsList(new GammaCsvParser(), GammaCsvTestWriter.write(offers), seed);
    }

    private static void assertStreamEqualsList(ProviderPayloadParser parser, String payload, long seed) {
        List<ProviderOffer> streamed = new ArrayList<>();
        parser.parse(new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)), streamed::add);

        assertThat(streamed).as("streamed offers, seed %d", seed).isEqualTo(parser.parse(payload));
    }
}
