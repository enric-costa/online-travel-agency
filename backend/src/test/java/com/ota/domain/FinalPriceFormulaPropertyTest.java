package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

class FinalPriceFormulaPropertyTest {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 200);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    @DisplayName("Feature: 018_budget_carrier_markup, Property 3: The final price follows the markup and "
            + "surcharge formula. **Validates: Requirements 4.1, 4.7, 4.8**")
    void finalPriceFollowsTheMarkupAndSurchargeFormula(long seed) {
        Random random = new Random(seed);
        OfferGenerator generator = new OfferGenerator(seed);

        Markup standard = new Markup(BigDecimal.valueOf(random.nextInt(10_001), 2));
        Markup budget = new Markup(BigDecimal.valueOf(random.nextInt(10_001), 2));

        List<ProviderOffer> offers = java.util.Arrays.stream(ProviderId.values())
                .flatMap(provider -> generator.offers(provider, 1, 6).stream())
                .toList();

        Map<String, CarrierType> known = new HashMap<>();
        offers.stream().flatMap(o -> o.segments().stream()).map(FlightSegment::carrierCode).distinct()
                .forEach(code -> {
                    int roll = random.nextInt(3);
                    if (roll > 0) {
                        known.put(code, roll == 1 ? CarrierType.BUDGET : CarrierType.FULL_SERVICE);
                    }
                });
        MarkupPolicy policy = new MarkupPolicy(standard, budget, code -> Optional.ofNullable(known.get(code)));

        offers.forEach(generated -> {
            Money base = new Money(BigDecimal.valueOf(random.nextInt(10_000_000), 2), generated.price().currency());
            ProviderOffer offer = new ProviderOffer(generated.provider(), generated.offerId(), generated.segments(), base);
            Money surcharge = new Money(BigDecimal.valueOf(random.nextInt(100_001), 2), base.currency());

            Markup applied = policy.markupFor(offer);
            PricedItinerary priced = PricedItinerary.of(offer, applied, surcharge);

            BigDecimal expected = base.amount()
                    .multiply(BigDecimal.ONE.add(applied.percent().divide(HUNDRED)))
                    .setScale(2, RoundingMode.HALF_UP)
                    .add(surcharge.amount());

            assertThat(priced.finalPrice().amount()).as("seed %d, offer %s", seed, offer.offerId())
                    .isEqualByComparingTo(expected);
            assertThat(priced.finalPrice().currency()).isEqualTo(base.currency());
            assertThat(priced.markupPercent()).isEqualByComparingTo(applied.percent());
            assertThat(priced.basePrice()).isEqualTo(base);
            assertThat(priced.surcharge()).isEqualTo(surcharge);
        });
    }
}
