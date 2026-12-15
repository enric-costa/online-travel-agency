package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FuelSurchargePolicyTest {

    private static final BigDecimal AMOUNT = new BigDecimal("45.00");
    private static final Instant T0 = Instant.parse("2030-01-01T08:00:00Z");

    private final List<LogRecord> warnings = new ArrayList<>();
    private final Logger julLogger = Logger.getLogger(FuelSurchargePolicy.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(record);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void captureWarnings() {
        julLogger.addHandler(handler);
    }

    @AfterEach
    void releaseWarnings() {
        julLogger.removeHandler(handler);
    }

    // Lower-case data, as the port allows: the directory normalises codes in any case.
    private static AirportDirectory directory() {
        Map<String, String> countries = Map.of("mad", "es", "lhr", "gb", "cdg", "fr", "jfk", "us");
        return code -> Optional.ofNullable(countries.get(code.strip().toLowerCase(Locale.ROOT)))
                .map(country -> country.toUpperCase(Locale.ROOT));
    }

    private static BlockedCountries blocked(String... countries) {
        Set<String> set = Set.of(countries);
        return set::contains;
    }

    private static FuelSurchargePolicy policy(BigDecimal amount, String... blockedCountries) {
        return new FuelSurchargePolicy(directory(), blocked(blockedCountries), amount);
    }

    private static ProviderOffer offer(String... airports) {
        List<FlightSegment> segments = new ArrayList<>();
        for (int i = 0; i < airports.length - 1; i++) {
            Instant departure = T0.plusSeconds(i * 20_000L);
            segments.add(new FlightSegment("IB", "Iberia", "IB" + (100 + i), airports[i], airports[i + 1],
                    departure, departure.plusSeconds(7_200)));
        }
        return new ProviderOffer(ProviderId.ALPHA, "A-1", segments, new Money(new BigDecimal("100.00"), "EUR"));
    }

    private static Money surcharge(String amount) {
        return new Money(new BigDecimal(amount), "EUR");
    }

    @Test
    void chargesTheSurchargeWhenTheOriginCountryIsBlocked() {
        assertThat(policy(AMOUNT, "ES").surchargeFor(offer("MAD", "LHR"))).isEqualTo(surcharge("45.00"));
    }

    @Test
    void doesNotChargeWhenOnlyAConnectionIsBlocked() {
        assertThat(policy(AMOUNT, "FR").surchargeFor(offer("MAD", "CDG", "LHR"))).isEqualTo(surcharge("0.00"));
    }

    @Test
    void doesNotChargeWhenOnlyTheDestinationIsBlocked() {
        assertThat(policy(AMOUNT, "GB").surchargeFor(offer("MAD", "CDG", "LHR"))).isEqualTo(surcharge("0.00"));
    }

    @Test
    void chargesOnceWhenOriginAndDestinationAreBlocked() {
        assertThat(policy(AMOUNT, "ES", "GB", "FR").surchargeFor(offer("MAD", "CDG", "LHR")))
                .isEqualTo(surcharge("45.00"));
    }

    @Test
    void doesNotChargeWithAnEmptyBlocklist() {
        assertThat(policy(AMOUNT).surchargeFor(offer("MAD", "LHR"))).isEqualTo(surcharge("0.00"));
    }

    @Test
    void chargesNothingWhenTheConfiguredAmountIsZero() {
        assertThat(policy(BigDecimal.ZERO, "ES").surchargeFor(offer("MAD", "LHR"))).isEqualTo(surcharge("0.00"));
    }

    @Test
    void resolvesLowerCaseAndPaddedOriginCodesFromTheDirectory() {
        assertThat(policy(AMOUNT, "ES").surchargeFor(offer(" mad ", "LHR"))).isEqualTo(surcharge("45.00"));
    }

    @Test
    void usesTheCurrencyOfTheOfferPrice() {
        ProviderOffer base = offer("MAD", "LHR");
        ProviderOffer usd = new ProviderOffer(base.provider(), base.offerId(), base.segments(),
                new Money(new BigDecimal("100.00"), "USD"));

        assertThat(policy(AMOUNT, "ES").surchargeFor(usd)).isEqualTo(new Money(AMOUNT, "USD"));
    }

    @Test
    void unknownOriginIsNotSurchargedAndWarnedOncePerCode() {
        FuelSurchargePolicy policy = policy(AMOUNT, "ES");

        List<Money> results = List.of(
                policy.surchargeFor(offer("XXX", "LHR")),
                policy.surchargeFor(offer("XXX", "MAD")),
                policy.surchargeFor(offer("XXX", "CDG")));

        assertThat(results).containsOnly(surcharge("0.00"));
        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst().getMessage()).contains("XXX");
    }

    @Test
    void unknownOriginsWithDifferentCodesAreWarnedSeparately() {
        FuelSurchargePolicy policy = policy(AMOUNT, "ES");

        policy.surchargeFor(offer("XXX", "LHR"));
        policy.surchargeFor(offer("YYY", "LHR"));

        assertThat(warnings).hasSize(2);
    }
}
