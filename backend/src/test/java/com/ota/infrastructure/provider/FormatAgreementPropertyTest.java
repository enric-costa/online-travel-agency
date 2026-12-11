package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FormatAgreementPropertyTest {

    private static final int CASES = 150;

    private final AlphaJsonParser alpha = new AlphaJsonParser();
    private final BetaXmlParser beta = new BetaXmlParser();
    private final GammaCsvParser gamma = new GammaCsvParser();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 6.1</b>
     */
    @DisplayName("Feature: 002_provider_adapters, Property 5: The three formats agree on the same flights")
    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 5: The three formats agree on the same flights [seed={0}]")
    @MethodSource("seeds")
    void threeFormatsAgreeOnTheSameFlights(long seed) {
        List<ProviderOffer> offers = new OfferGenerator(seed).offers(ProviderId.ALPHA, 0, 8);

        List<ProviderOffer> fromAlpha = alpha.parse(AlphaJsonTestWriter.write(offers));
        List<ProviderOffer> fromBeta = beta.parse(BetaXmlTestWriter.write(offers));
        List<ProviderOffer> fromGamma = gamma.parse(GammaCsvTestWriter.write(offers));

        assertThat(fromAlpha).as("alpha size, seed %d", seed).hasSameSizeAs(offers);
        assertAgree("alpha vs beta", seed, fromAlpha, fromBeta);
        assertAgree("alpha vs gamma", seed, fromAlpha, fromGamma);
        assertAgree("beta vs gamma", seed, fromBeta, fromGamma);
    }

    private static void assertAgree(String pair, long seed, List<ProviderOffer> left, List<ProviderOffer> right) {
        assertThat(right).as("%s: offer count, seed %d", pair, seed).hasSameSizeAs(left);
        for (int i = 0; i < left.size(); i++) {
            ProviderOffer l = left.get(i);
            ProviderOffer r = right.get(i);
            assertThat(r.segments()).as("%s: segments of offer %d, seed %d", pair, i, seed)
                    .isEqualTo(l.segments());
            assertThat(r.price()).as("%s: price of offer %d, seed %d", pair, i, seed).isEqualTo(l.price());
            assertThat(r.provider()).as("%s: provider differs, seed %d", pair, seed).isNotEqualTo(l.provider());
        }
    }
}
