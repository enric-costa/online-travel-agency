package com.ota.domain;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ItineraryKeyChangePropertyTest {

    private static final int CASES = 150;
    private static final String[] FLIGHT_NUMBER_TAILS = {"X", "|", ">", "%", "%7C", "%3E", "%25", "1|2", "1>2", "9"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 1.3, 1.6, 1.10</b>
     */
    @DisplayName("Feature: 007_cheapest_itinerary_with_markup, Property 2: Any Key_Field change changes the key "
            + "and its text")
    @ParameterizedTest(name = "Feature: 007_cheapest_itinerary_with_markup, Property 2: Any Key_Field change "
            + "changes the key and its text [seed={0}]")
    @MethodSource("seeds")
    void anyKeyFieldChangeChangesKeyAndText(long seed) {
        CollidingOfferGenerator generator = new CollidingOfferGenerator(seed);
        Random random = new Random(seed);
        List<ProviderOffer> offers = new ArrayList<>(generator.collidingOffers(1, 6));
        offers.addAll(generator.mixedOffers(1, 6));

        for (ProviderOffer offer : offers) {
            int index = random.nextInt(offer.segments().size());
            for (UnaryOperator<FlightSegment> change : changes(random)) {
                ProviderOffer changed = withSegment(offer, index, change.apply(offer.segments().get(index)));

                assertThat(ItineraryKey.of(changed)).isNotEqualTo(ItineraryKey.of(offer));
                assertThat(ItineraryKey.of(changed).asText()).isNotEqualTo(ItineraryKey.of(offer).asText());
            }
        }
    }

    private static List<UnaryOperator<FlightSegment>> changes(Random random) {
        String tail = FLIGHT_NUMBER_TAILS[random.nextInt(FLIGHT_NUMBER_TAILS.length)];
        long minutes = 1 + random.nextInt(5_000);
        return List.of(
                // Carrier code and flight number change together: the flight number must start with the code.
                s -> segment(s, otherCarrier(s.carrierCode()), otherCarrier(s.carrierCode()) + tail,
                        s.origin(), s.destination(), s.departure()),
                s -> segment(s, s.carrierCode(), s.flightNumber() + tail,
                        s.origin(), s.destination(), s.departure()),
                s -> segment(s, s.carrierCode(), s.flightNumber(),
                        otherAirport(s.origin()), s.destination(), s.departure()),
                s -> segment(s, s.carrierCode(), s.flightNumber(),
                        s.origin(), otherAirport(s.destination()), s.departure()),
                s -> segment(s, s.carrierCode(), s.flightNumber(),
                        s.origin(), s.destination(), s.departure().plus(minutes, ChronoUnit.MINUTES)));
    }

    private static FlightSegment segment(FlightSegment s, String carrierCode, String flightNumber, String origin,
            String destination, java.time.Instant departure) {
        return new FlightSegment(carrierCode, s.carrierName(), flightNumber, origin, destination, departure,
                departure.plus(Math.max(1, ChronoUnit.MINUTES.between(s.departure(), s.arrival())),
                        ChronoUnit.MINUTES));
    }

    private static ProviderOffer withSegment(ProviderOffer offer, int index, FlightSegment replacement) {
        List<FlightSegment> segments = new ArrayList<>(offer.segments());
        segments.set(index, replacement);
        return new ProviderOffer(offer.provider(), offer.offerId(), segments, offer.price());
    }

    private static String otherCarrier(String code) {
        return code.equals("ZZ") ? "YY" : "ZZ";
    }

    private static String otherAirport(String code) {
        return code.equals("ZZZ") ? "YYY" : "ZZZ";
    }
}
