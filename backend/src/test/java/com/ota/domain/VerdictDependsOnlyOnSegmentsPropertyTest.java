package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class VerdictDependsOnlyOnSegmentsPropertyTest {

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 200);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    @org.junit.jupiter.api.DisplayName("Feature: 008_itinerary_validation, Property 4: The verdict depends only on "
            + "segments and thresholds. **Validates: Requirements 3.3, 3.5**")
    void verdictIgnoresPriceProviderOfferIdAndCarrierNames(long seed) {
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ProviderOffer valid = generator.validOffer(policy);
        ItineraryValidator validator = ItineraryValidator.standard(policy);

        // Both a valid offer and a broken one, so the verdicts cover empty and non-empty results.
        List<ProviderOffer> offers = List.of(valid, generator.breakOneCondition(valid, policy).offer(),
                generator.breakSeveralConditions(valid, policy).offer());

        offers.forEach(offer -> {
            List<RuleName> first = validator.violations(offer);
            assertThat(validator.violations(offer)).as("second run, seed %d", seed).isEqualTo(first);
            assertThat(validator.isValid(offer)).isEqualTo(first.isEmpty());

            ProviderOffer changed = withOtherNonSegmentData(offer);
            assertThat(validator.violations(changed)).as("changed offer, seed %d", seed).isEqualTo(first);
            assertThat(validator.isValid(changed)).isEqualTo(first.isEmpty());
        });
    }

    private static ProviderOffer withOtherNonSegmentData(ProviderOffer offer) {
        ProviderId[] providers = ProviderId.values();
        ProviderId other = providers[(offer.provider().ordinal() + 1) % providers.length];
        List<FlightSegment> segments = offer.segments().stream()
                .map(s -> new FlightSegment(s.carrierCode(), "Renamed " + s.carrierName(), s.flightNumber(),
                        s.origin(), s.destination(), s.departure(), s.arrival()))
                .toList();
        return new ProviderOffer(other, "other-" + offer.offerId(), segments,
                new Money(BigDecimal.valueOf(9999), "USD"));
    }
}
