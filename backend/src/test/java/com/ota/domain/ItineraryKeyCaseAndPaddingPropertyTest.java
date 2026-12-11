package com.ota.domain;

import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ItineraryKeyCaseAndPaddingPropertyTest {

    private static final int CASES = 150;
    private static final String[] PADDING = {"", " ", "  ", "\t", " \t "};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.8</b>
     *
     * <p>{@link FlightSegment} requires the flight number to start with the upper-cased carrier code, so the
     * flight number keeps that prefix as is; its remainder gets random case and it gets trailing padding.
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 4: Code case and padding do not affect "
            + "the key")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 4: Code case and padding do "
            + "not affect the key [seed={0}]")
    @MethodSource("seeds")
    void caseAndPaddingDoNotAffectTheKey(long seed) {
        Random random = new Random(seed);
        List<ProviderOffer> offers = new CollidingOfferGenerator(seed).mixedOffers(1, 8);

        offers.forEach(offer -> {
            ProviderOffer disguised = new ProviderOffer(offer.provider(), offer.offerId(),
                    offer.segments().stream().map(segment -> disguise(segment, random)).toList(), offer.price());

            ItineraryKey original = ItineraryKey.of(offer);
            ItineraryKey rebuilt = ItineraryKey.of(disguised);

            assertThat(rebuilt).as("key for seed %d", seed).isEqualTo(original);
            assertThat(rebuilt.asText()).as("text for seed %d", seed).isEqualTo(original.asText());
        });
    }

    private static FlightSegment disguise(FlightSegment segment, Random random) {
        String carrierCode = segment.carrierCode();
        String flightNumber = segment.flightNumber();
        String flightRest = flightNumber.substring(carrierCode.length());
        return new FlightSegment(
                padded(randomCase(carrierCode, random), random),
                segment.carrierName(),
                flightNumber.substring(0, carrierCode.length()) + randomCase(flightRest, random)
                        + trailing(random),
                padded(randomCase(segment.origin(), random), random),
                padded(randomCase(segment.destination(), random), random),
                segment.departure(),
                segment.arrival());
    }

    private static String randomCase(String text, Random random) {
        return text.chars()
                .mapToObj(c -> String.valueOf((char) (random.nextBoolean()
                        ? Character.toLowerCase(c) : Character.toUpperCase(c))))
                .collect(Collectors.joining());
    }

    private static String padded(String text, Random random) {
        return PADDING[random.nextInt(PADDING.length)] + text + trailing(random);
    }

    private static String trailing(Random random) {
        return PADDING[random.nextInt(PADDING.length)];
    }
}
