package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 3: the segments of a Beta offer are ordered by the {@code seq} attribute of each {@code Slice}, not by
 * the order of the {@code Slice} elements in the document.
 *
 * <p>Validates: Requirements 4.6.
 */
class BetaSegmentOrderPropertyTest {

    private static final int CASES = 150;
    private static final int OFFERS_PER_CASE = 4;

    private final BetaXmlParser parser = new BetaXmlParser();

    static Stream<Long> seeds() {
        return LongStream.rangeClosed(1, CASES).boxed();
    }

    @ParameterizedTest(name = "Feature: 002_provider_adapters, Property 3: Beta segment order follows seq, "
            + "not document order [seed={0}]")
    @MethodSource("seeds")
    void segmentsFollowSeqWhateverTheDocumentOrder(long seed) {
        OfferGenerator generator = new OfferGenerator(seed);
        List<ProviderOffer> offers = IntStream.range(0, OFFERS_PER_CASE)
                .mapToObj(i -> multiSegmentOffer(generator, i))
                .toList();

        String xml = BetaXmlTestWriter.write(offers, UnaryOperator.identity(), new Random(seed));
        List<ProviderOffer> parsed = parser.parse(xml);

        assertThat(parsed).as("seed=%d", seed).isEqualTo(offers);
    }

    /** An offer with at least two segments, so that the order of the slices can matter. */
    private static ProviderOffer multiSegmentOffer(OfferGenerator generator, int index) {
        return Stream.iterate(0, attempt -> attempt + 1)
                .map(attempt -> generator.offer(ProviderId.BETA, index))
                .filter(offer -> offer.segments().size() >= 2)
                .findFirst()
                .orElseThrow();
    }
}
