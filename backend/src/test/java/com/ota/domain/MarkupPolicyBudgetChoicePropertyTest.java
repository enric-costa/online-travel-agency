package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.LongStream;

import com.ota.infrastructure.provider.OfferGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MarkupPolicyBudgetChoicePropertyTest {

    /** Codes that no generated directory knows, used to put unknown carriers into some offers. */
    private static final String[] UNKNOWN_CODES = {"X9", "Q7", "ZZZ"};

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 200);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    @DisplayName("Feature: 018_budget_carrier_markup, Property 1: The budget markup is chosen if and only if "
            + "a segment is budget. **Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.8**")
    void budgetMarkupIsChosenIffASegmentIsBudget(long seed) {
        Random random = new Random(seed);
        OfferGenerator generator = new OfferGenerator(seed);

        Markup standard = new Markup(BigDecimal.valueOf(random.nextInt(5_001), 2));
        Markup budget = new Markup(BigDecimal.valueOf(5_001 + random.nextInt(5_000), 2));

        List<ProviderOffer> offers = new ArrayList<>();
        for (ProviderId provider : ProviderId.values()) {
            generator.offers(provider, 1, 6).forEach(offer -> offers.add(withSomeUnknownCarriers(random, offer)));
        }

        Map<String, CarrierType> known = directoryFor(random, offers);
        CarrierDirectory directory = code -> Optional.ofNullable(known.get(code));
        MarkupPolicy policy = new MarkupPolicy(standard, budget, directory);

        offers.forEach(offer -> {
            boolean anyBudget = offer.segments().stream()
                    .anyMatch(s -> known.get(s.carrierCode()) == CarrierType.BUDGET);
            Markup expected = anyBudget ? budget : standard;

            assertThat(policy.markupFor(offer)).as("seed %d, offer %s", seed, offer.offerId()).isEqualTo(expected);

            List<FlightSegment> shuffled = new ArrayList<>(offer.segments());
            java.util.Collections.shuffle(shuffled, random);
            ProviderOffer reordered = new ProviderOffer(offer.provider(), offer.offerId(), shuffled, offer.price());
            assertThat(policy.markupFor(reordered)).as("shuffled, seed %d, offer %s", seed, offer.offerId())
                    .isEqualTo(expected);
        });
    }

    /** Each carrier code becomes budget, full service or absent from the directory, at random. */
    private static Map<String, CarrierType> directoryFor(Random random, List<ProviderOffer> offers) {
        Map<String, CarrierType> known = new HashMap<>();
        offers.stream()
                .flatMap(o -> o.segments().stream())
                .map(FlightSegment::carrierCode)
                .distinct()
                .filter(code -> !isUnknownCode(code))
                .forEach(code -> {
                    int roll = random.nextInt(5);
                    if (roll == 0) {
                        return;
                    }
                    known.put(code, roll <= 2 ? CarrierType.BUDGET : CarrierType.FULL_SERVICE);
                });
        return known;
    }

    private static boolean isUnknownCode(String code) {
        return List.of(UNKNOWN_CODES).contains(code);
    }

    /** Re-flies some segments with a carrier that is never in the directory. */
    private static ProviderOffer withSomeUnknownCarriers(Random random, ProviderOffer offer) {
        List<FlightSegment> segments = offer.segments().stream()
                .map(s -> random.nextInt(4) == 0 ? withCarrier(s, UNKNOWN_CODES[random.nextInt(UNKNOWN_CODES.length)]) : s)
                .toList();
        return new ProviderOffer(offer.provider(), offer.offerId(), segments, offer.price());
    }

    private static FlightSegment withCarrier(FlightSegment s, String code) {
        return new FlightSegment(code, "Unknown " + code, code + "100", s.origin(), s.destination(),
                s.departure(), s.arrival());
    }
}
