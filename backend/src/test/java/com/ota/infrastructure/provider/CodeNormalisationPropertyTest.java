package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightSegment;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import java.util.stream.LongStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 6: whatever the letter case of carrier and airport codes in the payload, parsed segments carry the
 * upper-case codes of the original offers.
 *
 * <p>In the Gamma format the carrier code is the start of the flight number, which the writer emits unchanged, so
 * only airport codes are case-rewritten there.
 *
 * <p>Validates: Requirements 6.3.
 */
class CodeNormalisationPropertyTest {

    private static final int CASES = 150;

    private final AlphaJsonParser alpha = new AlphaJsonParser();
    private final BetaXmlParser beta = new BetaXmlParser();
    private final GammaCsvParser gamma = new GammaCsvParser();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /** Rewrites each character to a random case; seeded so a failing case can be replayed. */
    private static UnaryOperator<String> randomCase(long seed) {
        Random random = new Random(seed);
        return code -> code.chars()
                .mapToObj(c -> String.valueOf((char) (random.nextBoolean()
                        ? Character.toLowerCase(c) : Character.toUpperCase(c))))
                .reduce("", String::concat);
    }

    private static void assertCodes(List<ProviderOffer> parsed, List<ProviderOffer> original, long seed) {
        assertThat(parsed).as("seed=%d offer count", seed).hasSameSizeAs(original);
        for (int i = 0; i < original.size(); i++) {
            List<FlightSegment> expected = original.get(i).segments();
            List<FlightSegment> actual = parsed.get(i).segments();
            assertThat(actual).as("seed=%d offer %d segment count", seed, i).hasSameSizeAs(expected);
            for (int j = 0; j < expected.size(); j++) {
                String where = "seed=%d offer %d segment %d".formatted(seed, i, j);
                assertThat(actual.get(j).carrierCode()).as(where + " carrier")
                        .isEqualTo(expected.get(j).carrierCode()).isEqualTo(expected.get(j).carrierCode().toUpperCase());
                assertThat(actual.get(j).origin()).as(where + " origin").isEqualTo(expected.get(j).origin());
                assertThat(actual.get(j).destination()).as(where + " destination")
                        .isEqualTo(expected.get(j).destination());
            }
        }
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 6: Codes are normalised to upper case [Alpha, seed={0}]")
    @MethodSource("seeds")
    void alphaCodesAreUpperCased(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 1, 8);

        assertCodes(alpha.parse(AlphaJsonTestWriter.write(offers, randomCase(seed))), offers, seed);
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 6: Codes are normalised to upper case [Beta, seed={0}]")
    @MethodSource("seeds")
    void betaCodesAreUpperCased(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.BETA, 1, 8);

        assertCodes(beta.parse(BetaXmlTestWriter.write(offers, randomCase(seed), null)), offers, seed);
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 6: Codes are normalised to upper case [Gamma, seed={0}]")
    @MethodSource("seeds")
    void gammaCodesAreUpperCased(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.GAMMA, 1, 8);

        assertCodes(gamma.parse(GammaCsvTestWriter.write(offers, randomCase(seed))), offers, seed);
    }
}
